package interaction

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strconv"
	"time"
	"xbs/internal/pkg/counter"
	"xbs/internal/pkg/errs"
	"xbs/internal/pkg/mq"
	"xbs/internal/pkg/snowflake"
	"xbs/internal/user"

	mysqlDriver "github.com/go-sql-driver/mysql"
	"github.com/redis/go-redis/v9"
)

type Service interface {
	Follow(ctx context.Context, me, target int64) error
	Unfollow(ctx context.Context, me, target int64) error
	FollowerIDs(ctx context.Context, authorID int64) ([]int64, error)
	FolloweeIDs(ctx context.Context, userID int64) ([]int64, error)
	// FollowerCount 粉丝数（Redis 缓存 10 分钟，缺失时 COUNT 回源），用于判断是否大 V。
	FollowerCount(ctx context.Context, authorID int64) (int64, error)
	// FollowedBigVs 返回 userID 关注的、粉丝数 >= threshold 的作者 ID（Redis 缓存，关注/取关时失效）。
	FollowedBigVs(ctx context.Context, userID, threshold int64) ([]int64, error)

	Like(ctx context.Context, userID, noteID int64) error
	Unlike(ctx context.Context, userID, noteID int64) error
	Collect(ctx context.Context, userID, noteID int64) error
	Uncollect(ctx context.Context, userID, noteID int64) error

	ApplyLikeEvent(ctx context.Context, ev mq.LikeEvent) error
	ApplyLikeEventsBatch(ctx context.Context, evs []mq.LikeEvent) error
	//
	CreateComment(ctx context.Context, userID, noteID int64, content string, parentID, replyTo int64) (*CommentDTO, error)
	ListComments(ctx context.Context, noteID, cursor int64, size int) ([]*CommentDTO, error)
	ListReplies(ctx context.Context, noteID, parentID, cursor int64, size int) ([]*CommentDTO, error)
	//
	RebuildCounts(ctx context.Context) error
	SetRankRecorder(r RankRecorder)
}
type UserLookup interface {
	BatchByIDs(ctx context.Context, ids []int64) (map[int64]*user.Author, error)
}

type service struct {
	repos   *Repos
	rdb     *redis.Client
	m       *mq.MQ
	noteSvc noteCounter
	users   UserLookup
	publish func(ctx context.Context, ev mq.LikeEvent) error
	rank    RankRecorder
}
type noteCounter interface {
	AddCountDelta(ctx context.Context, id int64, field string, delta int) error
	ListAllIDs(ctx context.Context) ([]int64, error)
	SetCounts(ctx context.Context, id int64, like, collect, comment int64) error
}

type RankRecorder interface {
	RecordScore(ctx context.Context, noteID int64, delta float64)
}

func (s *service) SetRankRecorder(r RankRecorder) { s.rank = r }

func NewService(repos *Repos, rdb *redis.Client, m *mq.MQ, noteSvc noteCounter, users UserLookup) Service {
	svc := &service{repos: repos, rdb: rdb, m: m, noteSvc: noteSvc, users: users}
	svc.publish = func(ctx context.Context, ev mq.LikeEvent) error {
		if m == nil {
			return nil
		}
		return m.PublishKey(ctx, mq.QueueLikeEvent, strconv.FormatInt(ev.NoteID, 10), ev)
	}
	return svc
}

// NewServiceForTest 注入 publish 便于单测
func NewServiceForTest(repos *Repos, rdb *redis.Client, publish func(ctx context.Context, ev mq.LikeEvent) error, noteSvc noteCounter, users UserLookup) Service {
	return &service{repos: repos, rdb: rdb, publish: publish, noteSvc: noteSvc, users: users}
}
func (s *service) Follow(ctx context.Context, me, target int64) error {
	if me == target || me == 0 || target == 0 {
		return errs.ErrParam
	}
	if err := s.repos.Follow.InsertIgnore(ctx, me, target); err != nil {
		// 外键 violation:目标用户(或自己)不存在
		var sqlErr *mysqlDriver.MySQLError
		if errors.As(err, &sqlErr) && sqlErr.Number == 1452 {
			return errs.ErrUserNotFound
		}
		return err
	}
	s.invalidateBigV(ctx, me)
	return nil
}
func (s *service) Unfollow(ctx context.Context, me, target int64) error {
	if err := s.repos.Follow.Delete(ctx, me, target); err != nil {
		return err
	}
	s.invalidateBigV(ctx, me)
	return nil
}

func (s *service) FollowerIDs(ctx context.Context, authorID int64) ([]int64, error) {
	return s.repos.Follow.FollowerIDs(ctx, authorID)
}

func (s *service) Like(ctx context.Context, userID, noteID int64) error {
	return s.react(ctx, counter.KindLike, userID, noteID, 1)
}
func (s *service) Unlike(ctx context.Context, userID, noteID int64) error {
	return s.react(ctx, counter.KindLike, userID, noteID, -1)
}
func (s *service) Collect(ctx context.Context, userID, noteID int64) error {
	return s.react(ctx, counter.KindCollect, userID, noteID, 1)
}
func (s *service) Uncollect(ctx context.Context, userID, noteID int64) error {
	return s.react(ctx, counter.KindCollect, userID, noteID, -1)
}

// react：Lua 原子执行 SETBIT 判重（第一层幂等）+ INCRBY 实时计数 → 发 MQ 异步落库。
func (s *service) react(ctx context.Context, kind string, userID, noteID int64, delta int) error {
	changed, err := counter.ToggleBitmap(ctx, s.rdb, kind, userID, noteID, delta)
	if err != nil {
		return err
	}
	if !changed {
		return nil // 幂等：重复操作直接成功
	}
	if s.rank != nil {
		w := 1.0
		if kind == counter.KindCollect {
			w = 5.0
		}
		s.rank.RecordScore(ctx, noteID, w*float64(delta))
	}
	return s.publish(ctx, mq.LikeEvent{Kind: kind, NoteID: noteID, UserID: userID, Delta: delta})
}
func (s *service) ApplyLikeEvent(c context.Context, ev mq.LikeEvent) error {
	var repo interface {
		InsertIgnore(ctx context.Context, userID, noteID int64) (bool, error)
		Delete(ctx context.Context, userID, noteID int64) (bool, error)
	}
	var field string
	switch ev.Kind {
	case counter.KindLike:
		repo, field = s.repos.Like, "like_count"
	case counter.KindCollect:
		repo, field = s.repos.Collect, "collect_count"
	default:
		return errs.ErrParam
	}
	if ev.Delta > 0 {
		created, err := repo.InsertIgnore(c, ev.UserID, ev.NoteID)
		if err != nil {
			return err
		}
		if !created {
			return nil //重复事件，跳过
		}
		return s.noteSvc.AddCountDelta(c, ev.NoteID, field, 1)
	}
	deleted, err := repo.Delete(c, ev.UserID, ev.NoteID)
	if err != nil {
		return err
	}
	if !deleted {
		return nil
	}
	return s.noteSvc.AddCountDelta(c, ev.NoteID, field, -1)
}
func (s *service) toCommentDTO(c *Comment) *CommentDTO {
	return &CommentDTO{
		ID: c.ID, NoteID: c.NoteID, UserID: c.UserID, Content: c.Content,
		ParentID: c.ParentID, ReplyTo: c.ReplyTo, ReplyCount: c.ReplyCount,
		CreatedAt: c.CreatedAt,
	}
}

func (s *service) enrichComments(ctx context.Context, dtos []*CommentDTO) {
	if s.users == nil {
		return
	}
	ids := map[int64]struct{}{}
	for _, d := range dtos {
		if d.UserID > 0 {
			ids[d.UserID] = struct{}{}
		}
		if d.ReplyTo > 0 {
			ids[d.ReplyTo] = struct{}{}
		}
	}
	if len(ids) == 0 {
		return
	}
	list := make([]int64, 0, len(ids))
	for id := range ids {
		list = append(list, id)
	}
	authors, err := s.users.BatchByIDs(ctx, list)
	if err != nil {
		return
	}
	for _, d := range dtos {
		if a, ok := authors[d.UserID]; ok {
			d.Author = a
		}
		if d.ReplyTo > 0 {
			if a, ok := authors[d.ReplyTo]; ok {
				d.ReplyToAuthor = a
			}
		}
	}
}

func (s *service) CreateComment(ctx context.Context, userID, noteID int64, content string, parentID, replyTo int64) (*CommentDTO, error) {
	if content == "" {
		return nil, errs.ErrParam
	}
	if parentID > 0 {
		parent, err := s.repos.Comment.FindByID(ctx, parentID)
		if err != nil {
			return nil, errs.ErrCommentNotFound
		}
		if parent.NoteID != noteID {
			return nil, errs.ErrCommentNotFound
		}
		if parent.ParentID != 0 {
			return nil, errs.ErrParam // 回复只能挂在顶级评论下
		}
	}
	c := &Comment{
		ID: snowflake.NextID(), NoteID: noteID, UserID: userID,
		Content: content, ParentID: parentID, ReplyTo: replyTo,
	}
	// 写为低频操作直接入库
	if err := s.repos.Comment.Create(ctx, c); err != nil {
		return nil, err
	}
	if parentID > 0 {
		if err := s.repos.Comment.IncrementReplyCount(ctx, parentID, 1); err != nil {
			return nil, err
		}
	}
	// 原子更新 db 计数
	if err := s.noteSvc.AddCountDelta(ctx, noteID, "comment_count", 1); err != nil {
		return nil, err
	}
	// 更新 redis
	if s.rdb != nil {
		_ = s.rdb.Incr(ctx, counter.CountKey(counter.KindComment, noteID)).Err()
	}
	if s.rank != nil {
		s.rank.RecordScore(ctx, noteID, 3.0)
	}
	dto := s.toCommentDTO(c)
	s.enrichComments(ctx, []*CommentDTO{dto})
	return dto, nil
}

func (s *service) ListComments(ctx context.Context, noteID, cursor int64, size int) ([]*CommentDTO, error) {
	if size <= 0 || size > 50 {
		size = 20
	}
	cs, err := s.repos.Comment.ListTopLevelByNote(ctx, noteID, cursor, size)
	if err != nil {
		return nil, err
	}
	out := make([]*CommentDTO, 0, len(cs))
	for _, c := range cs {
		out = append(out, s.toCommentDTO(c))
	}
	s.enrichComments(ctx, out)
	return out, nil
}

func (s *service) ListReplies(ctx context.Context, noteID, parentID, cursor int64, size int) ([]*CommentDTO, error) {
	if size <= 0 || size > 50 {
		size = 20
	}
	parent, err := s.repos.Comment.FindByID(ctx, parentID)
	if err != nil {
		return nil, errs.ErrCommentNotFound
	}
	if parent.NoteID != noteID {
		return nil, errs.ErrCommentNotFound
	}
	cs, err := s.repos.Comment.ListReplies(ctx, parentID, cursor, size)
	if err != nil {
		return nil, err
	}
	out := make([]*CommentDTO, 0, len(cs))
	for _, c := range cs {
		out = append(out, s.toCommentDTO(c))
	}
	s.enrichComments(ctx, out)
	return out, nil
}

// RebuildCounts: 关系表是唯一事实来源-Redis 丢失后从表中重建计数与 Bitmap
func (s *service) RebuildCounts(ctx context.Context) error {
	noteids, err := s.noteSvc.ListAllIDs(ctx)
	if err != nil {
		return err
	}
	for _, noteid := range noteids {
		like, err := s.repos.Like.CountByNote(ctx, noteid)
		if err != nil {
			return err
		}
		comment, err := s.repos.Comment.CountByNote(ctx, noteid)
		if err != nil {
			return err
		}
		collect, err := s.repos.Collect.CountByNote(ctx, noteid)
		if err != nil {
			return err
		}
		if err := s.rdb.Set(ctx, counter.CountKey(counter.KindLike, noteid), like, 0).Err(); err != nil {
			return err
		}
		if err := s.rdb.Set(ctx, counter.CountKey(counter.KindCollect, noteid), collect, 0).Err(); err != nil {
			return err
		}
		if err := s.rdb.Set(ctx, counter.CountKey(counter.KindComment, noteid), comment, 0).Err(); err != nil {
			return err
		}
		// 同步重建点赞/收藏 Bitmap
		if err := s.rebuildBitmap(ctx, counter.KindLike, noteid, s.repos.Like.UserIDsByNote); err != nil {
			return err
		}
		if err := s.rebuildBitmap(ctx, counter.KindCollect, noteid, s.repos.Collect.UserIDsByNote); err != nil {
			return err
		}
		if err := s.noteSvc.SetCounts(ctx, noteid, like, collect, comment); err != nil {
			return err
		}
	}
	return nil
}

func (s *service) rebuildBitmap(ctx context.Context, kind string, noteID int64, fetch func(context.Context, int64) ([]int64, error)) error {
	uids, err := fetch(ctx, noteID)
	if err != nil {
		return err
	}
	key := counter.BitmapKey(kind, noteID)
	pipe := s.rdb.Pipeline()
	pipe.Del(ctx, key)
	for _, uid := range uids {
		if uid >= 0 {
			pipe.SetBit(ctx, key, uid, 1)
		}
	}
	_, err = pipe.Exec(ctx)
	return err
}
const (
	followerCountTTL = 10 * time.Minute
	bigVListTTL      = 5 * time.Minute
)

func followerCountKey(id int64) string { return fmt.Sprintf("user:follower_count:%d", id) }
func bigVListKey(uid int64) string     { return fmt.Sprintf("user:followed_bigv:%d", uid) }

func (s *service) invalidateBigV(ctx context.Context, uid int64) {
	if s.rdb != nil {
		_ = s.rdb.Del(ctx, bigVListKey(uid)).Err()
	}
}

func (s *service) FolloweeIDs(ctx context.Context, userID int64) ([]int64, error) {
	return s.repos.Follow.FolloweeIDs(ctx, userID)
}

func (s *service) FollowerCount(ctx context.Context, authorID int64) (int64, error) {
	if s.rdb != nil {
		if v, err := s.rdb.Get(ctx, followerCountKey(authorID)).Int64(); err == nil {
			return v, nil
		}
	}
	n, err := s.repos.Follow.CountFollowers(ctx, authorID)
	if err != nil {
		return 0, err
	}
	if s.rdb != nil {
		_ = s.rdb.Set(ctx, followerCountKey(authorID), n, followerCountTTL).Err()
	}
	return n, nil
}

func (s *service) FollowedBigVs(ctx context.Context, userID, threshold int64) ([]int64, error) {
	key := bigVListKey(userID)
	if s.rdb != nil {
		if raw, err := s.rdb.Get(ctx, key).Result(); err == nil {
			var ids []int64
			if json.Unmarshal([]byte(raw), &ids) == nil {
				return ids, nil
			}
		}
	}
	followees, err := s.repos.Follow.FolloweeIDs(ctx, userID)
	if err != nil {
		return nil, err
	}
	counts, err := s.followerCounts(ctx, followees)
	if err != nil {
		return nil, err
	}
	ids := make([]int64, 0)
	for _, id := range followees {
		if counts[id] >= threshold {
			ids = append(ids, id)
		}
	}
	if s.rdb != nil {
		b, _ := json.Marshal(ids)
		_ = s.rdb.Set(ctx, key, b, bigVListTTL).Err()
	}
	return ids, nil
}

// followerCounts 批量取粉丝数：先一次 MGET 取缓存，缺失的合并成一条 GROUP BY 回源并回填缓存。
func (s *service) followerCounts(ctx context.Context, ids []int64) (map[int64]int64, error) {
	out := make(map[int64]int64, len(ids))
	var miss []int64
	if s.rdb != nil && len(ids) > 0 {
		keys := make([]string, len(ids))
		for i, id := range ids {
			keys[i] = followerCountKey(id)
		}
		vals, err := s.rdb.MGet(ctx, keys...).Result()
		if err == nil {
			for i, v := range vals {
				if str, ok := v.(string); ok {
					if n, e := strconv.ParseInt(str, 10, 64); e == nil {
						out[ids[i]] = n
						continue
					}
				}
				miss = append(miss, ids[i])
			}
		} else {
			miss = ids
		}
	} else {
		miss = ids
	}
	if len(miss) == 0 {
		return out, nil
	}
	got, err := s.repos.Follow.CountFollowersBatch(ctx, miss)
	if err != nil {
		return nil, err
	}
	var pipe redis.Pipeliner
	if s.rdb != nil {
		pipe = s.rdb.Pipeline()
	}
	for _, id := range miss {
		out[id] = got[id]
		if pipe != nil {
			pipe.Set(ctx, followerCountKey(id), got[id], followerCountTTL)
		}
	}
	if pipe != nil {
		_, _ = pipe.Exec(ctx)
	}
	return out, nil
}

// ApplyLikeEventsBatch 批量折叠并聚合落库：
// 1. 同一 (kind, noteID, userID) 在批内折叠为最后一次状态
// 2. 按 (kind, noteID) 分组做批量 INSERT IGNORE / DELETE，用 RowsAffected 算真实净增量
// 3. 每个笔记每批仅执行一次 notes 计数 UPDATE，消除热点笔记行锁争用
func (s *service) ApplyLikeEventsBatch(ctx context.Context, evs []mq.LikeEvent) error {
	if len(evs) == 0 {
		return nil
	}
	type key struct {
		kind           string
		noteID, userID int64
	}
	folded := make(map[key]int, len(evs))
	for _, ev := range evs {
		if ev.Kind != counter.KindLike && ev.Kind != counter.KindCollect {
			continue
		}
		folded[key{kind: ev.Kind, noteID: ev.NoteID, userID: ev.UserID}] = ev.Delta
	}

	type groupKey struct {
		kind   string
		noteID int64
	}
	type ops struct {
		adds []int64
		dels []int64
	}
	groups := make(map[groupKey]*ops)
	for k, delta := range folded {
		gk := groupKey{kind: k.kind, noteID: k.noteID}
		g, ok := groups[gk]
		if !ok {
			g = &ops{}
			groups[gk] = g
		}
		if delta > 0 {
			g.adds = append(g.adds, k.userID)
		} else if delta < 0 {
			g.dels = append(g.dels, k.userID)
		}
	}

	for gk, g := range groups {
		var repo interface {
			BatchInsertIgnore(ctx context.Context, noteID int64, userIDs []int64) (int64, error)
			BatchDeleteByNote(ctx context.Context, noteID int64, userIDs []int64) (int64, error)
		}
		var field string
		if gk.kind == counter.KindLike {
			repo, field = s.repos.Like, "like_count"
		} else {
			repo, field = s.repos.Collect, "collect_count"
		}
		var inserted, deleted int64
		var err error
		if len(g.adds) > 0 {
			if inserted, err = repo.BatchInsertIgnore(ctx, gk.noteID, g.adds); err != nil {
				return err
			}
		}
		if len(g.dels) > 0 {
			if deleted, err = repo.BatchDeleteByNote(ctx, gk.noteID, g.dels); err != nil {
				return err
			}
		}
		if net := int(inserted - deleted); net != 0 {
			if err := s.noteSvc.AddCountDelta(ctx, gk.noteID, field, net); err != nil {
				return err
			}
		}
	}
	return nil
}