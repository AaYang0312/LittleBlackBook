package feed

import (
	"context"
	"fmt"
	"strconv"
	"time"
	"xbs/internal/note"
	"xbs/internal/pkg/metrics"
	"xbs/internal/pkg/mq"

	"github.com/redis/go-redis/v9"
)

const fanoutBatch = 500

func InboxKey(userID int64) string { return fmt.Sprintf("feed:inbox:%d", userID) }

type FollowerLister interface {
	FollowerIDs(ctx context.Context, authorID int64) ([]int64, error)
}
type NoteLister interface {
	BatchByIDs(ctx context.Context, ids []int64) ([]*note.NoteDTO, error)
}
type Service interface {
	HandleFanout(ctx context.Context, ev mq.FanoutEvent) error
	Inbox(ctx context.Context, userID int64, offset, size int) ([]*note.NoteDTO, error)
}

type service struct {
	rdb      *redis.Client
	notes    NoteLister
	follows  FollowerLister
	inboxMax int64
}

func NewService(rdb *redis.Client, notes NoteLister, follows FollowerLister, inboxMax int) Service {
	return &service{
		rdb:      rdb,
		notes:    notes,
		follows:  follows,
		inboxMax: int64(inboxMax),
	}
}

// HandleFanout 把笔记推入每个粉丝的 Inbox(ZSet)，并修剪最新 InboxMax 条
func (s *service) HandleFanout(ctx context.Context, ev mq.FanoutEvent) error {
	start := time.Now()
	defer func() { metrics.FanoutDuration.Observe(time.Since(start).Seconds()) }()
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

func (s *service) Inbox(ctx context.Context, userID int64, offset, size int) ([]*note.NoteDTO, error) {
	if size <= 0 || size > 50 {
		size = 20
	}
	// Redis ZSet 读信箱拿 IDs
	strIDs, err := s.rdb.ZRangeArgs(ctx, redis.ZRangeArgs{Key: InboxKey(userID), Start: int64(offset), Stop: int64(offset + size - 1), Rev: true}).Result()
	if err != nil {
		return nil, err
	}
	// []string 转 []int
	ids := make([]int64, 0, len(strIDs))
	for _, s2 := range strIDs {
		if id, err := strconv.ParseInt(s2, 10, 64); err == nil {
			ids = append(ids, id)
		}
	}
	// 从数据库拿到实际存在的 notes
	ns, err := s.notes.BatchByIDs(ctx, ids)
	if err != nil {
		return nil, err
	}
	// 重排并组合
	tmp := make(map[int64]*note.NoteDTO, len(ns))
	for _, n := range ns {
		tmp[n.ID] = n
	}
	out := make([]*note.NoteDTO, 0, len(ids))
	for _, id := range ids {
		if n, ok := tmp[id]; ok {
			out = append(out, n)
		}
	}
	return out, nil
}



