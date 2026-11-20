package feed

import (
	"context"
	"fmt"
	"log/slog"
	"sort"
	"strconv"
	"strings"
	"time"
	"xbs/internal/note"
	"xbs/internal/pkg/errs"
	"xbs/internal/pkg/metrics"
	"xbs/internal/pkg/mq"

	"github.com/redis/go-redis/v9"
)

const (
	fanoutBatch      = 500
	defaultOutboxMax = 1000
	tieSlack         = 50 // 游标同毫秒的并列条目上限（用于取数时多取几条再过滤）
)

func InboxKey(userID int64) string  { return fmt.Sprintf("feed:inbox:%d", userID) }
func OutboxKey(userID int64) string { return fmt.Sprintf("feed:outbox:%d", userID) }

// FollowGraph 是 feed 对关注关系的依赖（由 interaction.Service 满足）。
type FollowGraph interface {
	FollowerIDs(ctx context.Context, authorID int64) ([]int64, error)
	FolloweeIDs(ctx context.Context, userID int64) ([]int64, error)
	FollowerCount(ctx context.Context, authorID int64) (int64, error)
	FollowedBigVs(ctx context.Context, userID, threshold int64) ([]int64, error)
}

// FollowerLister 保留旧名，便于测试与 worker 装配。
type FollowerLister = FollowGraph

type NoteLister interface {
	BatchByIDs(ctx context.Context, ids []int64) ([]*note.NoteDTO, error)
	ListByAuthorsBefore(ctx context.Context, authorIDs []int64, beforeSec, beforeID int64, size int) ([]*note.NoteDTO, error)
	FillUserStatus(ctx context.Context, userID int64, dtos []*note.NoteDTO)
}

// Page 关注页分页结果。NextCursor 形如 "ts:noteId"，空表示没有更多。
type Page struct {
	List       []*note.NoteDTO `json:"list"`
	NextCursor string          `json:"next_cursor"`
	HasMore    bool            `json:"has_more"`
}

type Service interface {
	HandleFanout(ctx context.Context, ev mq.FanoutEvent) error
	Following(ctx context.Context, userID int64, cursor string, size int) (*Page, error)
}

type Option func(*service)

// WithBigVThreshold 粉丝数 >= n 的作者走拉模式（不写粉丝 inbox）。0 表示关闭（纯推模式）。
func WithBigVThreshold(n int64) Option { return func(s *service) { s.bigVThreshold = n } }

// WithOutboxMax 每个作者 outbox 保留的最新笔记条数。
func WithOutboxMax(n int64) Option { return func(s *service) { s.outboxMax = n } }

type service struct {
	rdb           *redis.Client
	notes         NoteLister
	follows       FollowGraph
	inboxMax      int64
	outboxMax     int64
	bigVThreshold int64
}

func NewService(rdb *redis.Client, notes NoteLister, follows FollowGraph, inboxMax int, opts ...Option) Service {
	s := &service{rdb: rdb, notes: notes, follows: follows, inboxMax: int64(inboxMax), outboxMax: defaultOutboxMax}
	for _, o := range opts {
		o(s)
	}
	if s.inboxMax <= 0 {
		s.inboxMax = 500
	}
	if s.outboxMax <= 0 {
		s.outboxMax = defaultOutboxMax
	}
	return s
}

// HandleFanout：作者 outbox 总是写；粉丝数低于阈值才把笔记推入粉丝 inbox（写扩散），
// 大 V 只写一次 outbox，由读路径动态归并（读扩散）。
func (s *service) HandleFanout(ctx context.Context, ev mq.FanoutEvent) error {
	start := time.Now()
	defer func() { metrics.FanoutDuration.Observe(time.Since(start).Seconds()) }()

	out := OutboxKey(ev.AuthorID)
	p := s.rdb.Pipeline()
	p.ZAdd(ctx, out, redis.Z{Score: float64(ev.Ts), Member: ev.NoteID})
	p.ZRemRangeByRank(ctx, out, 0, -(s.outboxMax + 1))
	if _, err := p.Exec(ctx); err != nil {
		return err
	}
	metrics.FanoutWrites.Inc()

	if s.bigVThreshold > 0 {
		n, err := s.follows.FollowerCount(ctx, ev.AuthorID)
		if err != nil {
			return err
		}
		if n >= s.bigVThreshold {
			metrics.FanoutSkippedBigV.Inc()
			slog.Info("bigv author, pull mode", "author", ev.AuthorID, "followers", n)
			return nil
		}
	}

	fans, err := s.follows.FollowerIDs(ctx, ev.AuthorID)
	if err != nil {
		return err
	}
	// 每批 fanoutBatch 个粉丝合并成一次 pipeline（每个粉丝 ZADD + 修剪两条命令，一次 RTT）
	for start := 0; start < len(fans); start += fanoutBatch {
		end := min(start+fanoutBatch, len(fans))
		pipe := s.rdb.Pipeline()
		for _, fanID := range fans[start:end] {
			key := InboxKey(fanID)
			pipe.ZAdd(ctx, key, redis.Z{Score: float64(ev.Ts), Member: ev.NoteID})
			pipe.ZRemRangeByRank(ctx, key, 0, -(s.inboxMax + 1))
		}
		if _, err := pipe.Exec(ctx); err != nil {
			return err
		}
		metrics.FanoutWrites.Add(float64(end - start))
	}
	return nil
}

// entry 是 timeline 里的一条：时间戳(ms) + 笔记 ID，按 (ts, id) 倒序全序。
type entry struct{ ts, id int64 }

func (e entry) before(c cursor) bool { // 严格排在游标之后（更旧）
	return !c.set || e.ts < c.ts || (e.ts == c.ts && e.id < c.id)
}

type cursor struct {
	set    bool
	ts, id int64
}

func parseCursor(s string) (cursor, error) {
	if s == "" {
		return cursor{}, nil
	}
	a, b, ok := strings.Cut(s, ":")
	if !ok {
		return cursor{}, errs.ErrParam
	}
	ts, e1 := strconv.ParseInt(a, 10, 64)
	id, e2 := strconv.ParseInt(b, 10, 64)
	if e1 != nil || e2 != nil || ts < 0 {
		return cursor{}, errs.ErrParam
	}
	return cursor{set: true, ts: ts, id: id}, nil
}

func (e entry) String() string { return fmt.Sprintf("%d:%d", e.ts, e.id) }

// rangeBefore 取某个 ZSet 中严格早于游标的前 n 条（score 倒序，同分按 member 倒序）。
func rangeBefore(ctx context.Context, c redis.Cmdable, key string, cur cursor, n int) *redis.ZSliceCmd {
	max, count := "+inf", n
	if cur.set {
		max = strconv.FormatInt(cur.ts, 10) // 含同毫秒，之后在内存里按 id 过滤
		count += tieSlack
	}
	return c.ZRangeArgsWithScores(ctx, redis.ZRangeArgs{
		Key: key, ByScore: true, Rev: true, Start: max, Stop: "-inf", Offset: 0, Count: int64(count),
	})
}

func toEntries(zs []redis.Z, cur cursor) []entry {
	out := make([]entry, 0, len(zs))
	for _, z := range zs {
		idStr, _ := z.Member.(string)
		id, err := strconv.ParseInt(idStr, 10, 64)
		if err != nil {
			continue
		}
		e := entry{ts: int64(z.Score), id: id}
		if e.before(cur) {
			out = append(out, e)
		}
	}
	return out
}

func (s *service) Following(ctx context.Context, userID int64, cursorStr string, size int) (*Page, error) {
	if size <= 0 || size > 50 {
		size = 20
	}
	cur, err := parseCursor(cursorStr)
	if err != nil {
		return nil, err
	}
	fetch := size + 1 // 多取 1 条判断 has_more

	// 读 inbox（推）+ 关注的大 V 的 outbox（拉），同一次 pipeline 取回。
	var bigVs []int64
	if s.bigVThreshold > 0 {
		if bigVs, err = s.follows.FollowedBigVs(ctx, userID, s.bigVThreshold); err != nil {
			return nil, err
		}
	}
	pipe := s.rdb.Pipeline()
	inboxCmd := rangeBefore(ctx, pipe, InboxKey(userID), cur, fetch)
	cardCmd := pipe.ZCard(ctx, InboxKey(userID))
	outCmds := make([]*redis.ZSliceCmd, len(bigVs))
	outCards := make([]*redis.IntCmd, len(bigVs))
	for i, a := range bigVs {
		outCmds[i] = rangeBefore(ctx, pipe, OutboxKey(a), cur, fetch)
		outCards[i] = pipe.ZCard(ctx, OutboxKey(a))
	}
	if _, err := pipe.Exec(ctx); err != nil && err != redis.Nil {
		return nil, err
	}

	inboxEntries := toEntries(inboxCmd.Val(), cur)
	merged := append([]entry(nil), inboxEntries...)
	// outbox 可能已被修剪（最老的笔记不在里面）
	trimmed := cardCmd.Val() >= s.inboxMax && len(inboxEntries) < fetch
	for i := range bigVs {
		es := toEntries(outCmds[i].Val(), cur)
		merged = append(merged, es...)
		if outCards[i].Val() >= s.outboxMax && len(es) < fetch {
			trimmed = true
		}
	}
	sort.Slice(merged, func(i, j int) bool {
		if merged[i].ts != merged[j].ts {
			return merged[i].ts > merged[j].ts
		}
		return merged[i].id > merged[j].id
	})
	merged = dedupe(merged)

	// Redis 覆盖不到本页（timeline 被修剪后翻到更早）时，整页回源 MySQL（事实源）。
	if len(merged) < fetch && trimmed {
		return s.fallback(ctx, userID, cur, size)
	}

	hasMore := len(merged) > size
	if hasMore {
		merged = merged[:size]
	}
	ids := make([]int64, len(merged))
	for i, e := range merged {
		ids[i] = e.id
	}
	list, err := s.hydrate(ctx, ids)
	if err != nil {
		return nil, err
	}
	p := &Page{List: list, HasMore: hasMore}
	if hasMore && len(merged) > 0 {
		p.NextCursor = merged[len(merged)-1].String()
	}
	return p, nil
}

func dedupe(es []entry) []entry {
	out := es[:0]
	var last entry
	for i, e := range es {
		if i > 0 && e == last {
			continue
		}
		out = append(out, e)
		last = e
	}
	return out
}

// hydrate 批量取详情并按 ids 顺序重排；已被删除的笔记自动跳过。
func (s *service) hydrate(ctx context.Context, ids []int64) ([]*note.NoteDTO, error) {
	ns, err := s.notes.BatchByIDs(ctx, ids)
	if err != nil {
		return nil, err
	}
	byID := make(map[int64]*note.NoteDTO, len(ns))
	for _, n := range ns {
		byID[n.ID] = n
	}
	out := make([]*note.NoteDTO, 0, len(ids))
	for _, id := range ids {
		if n, ok := byID[id]; ok {
			out = append(out, n)
		}
	}
	return out, nil
}

// fallback 从 MySQL 查关注作者的笔记，游标语义与 Redis 路径一致。
func (s *service) fallback(ctx context.Context, userID int64, cur cursor, size int) (*Page, error) {
	followees, err := s.follows.FolloweeIDs(ctx, userID)
	if err != nil {
		return nil, err
	}
	var beforeSec int64
	if cur.set {
		beforeSec = cur.ts / 1000
	}
	ns, err := s.notes.ListByAuthorsBefore(ctx, followees, beforeSec, cur.id, size+1)
	if err != nil {
		return nil, err
	}
	p := &Page{}
	if len(ns) > size {
		p.HasMore = true
		ns = ns[:size]
	}
	s.notes.FillUserStatus(ctx, userID, ns)
	p.List = ns
	if p.HasMore && len(ns) > 0 {
		last := ns[len(ns)-1]
		p.NextCursor = entry{ts: last.CreatedAt.Unix() * 1000, id: last.ID}.String()
	}
	return p, nil
}

