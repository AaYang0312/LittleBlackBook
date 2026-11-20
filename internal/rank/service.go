package rank

import (
	"context"
	"fmt"
	"log/slog"
	"strconv"
	"time"
	"xbs/internal/note"

	"github.com/redis/go-redis/v9"
)

const (
	Hot24hKey   = "rank:hot:24h"
	bucketTTL   = 26 * time.Hour
	windowHours = 24
)

func BucketKey(t time.Time) string {
	return fmt.Sprintf("rank:hot:%s", t.Format("2006010215"))
}

type NoteLister interface {
	BatchByIDs(ctx context.Context, ids []int64) ([]*note.NoteDTO, error)
	FillUserStatus(ctx context.Context, userID int64, dtos []*note.NoteDTO)
}

type Service interface {
	RecordScore(ctx context.Context, noteID int64, delta float64)
	Refresh24h(ctx context.Context) error
	Hot(ctx context.Context, userID int64, size int) ([]*note.NoteDTO, error)
	StartScheduler(ctx context.Context, interval time.Duration)
}

type service struct {
	rdb   *redis.Client
	notes NoteLister
}

func NewService(rdb *redis.Client, notes NoteLister) Service {
	return &service{rdb: rdb, notes: notes}
}

// RecordScore 往当前小时桶写入热度增量（点赞+1、评论+3、收藏+5）。
func (s *service) RecordScore(ctx context.Context, noteID int64, delta float64) {
	if s.rdb == nil || noteID <= 0 || delta == 0 {
		return
	}
	key := BucketKey(time.Now())
	pipe := s.rdb.Pipeline()
	pipe.ZIncrBy(ctx, key, delta, strconv.FormatInt(noteID, 10))
	pipe.Expire(ctx, key, bucketTTL)
	_, _ = pipe.Exec(ctx)
}

// Refresh24h 将最近 24 个小时桶按时间衰减权重 ZUNIONSTORE 合并到临时榜，再原子 RENAME 到正式榜。
func (s *service) Refresh24h(ctx context.Context) error {
	if s.rdb == nil {
		return nil
	}
	now := time.Now()
	keys := make([]string, windowHours)
	weights := make([]float64, windowHours)
	for i := 0; i < windowHours; i++ {
		keys[i] = BucketKey(now.Add(-time.Duration(i) * time.Hour))
		weights[i] = 1.0 / (1.0 + 0.1*float64(i))
	}
	tmpKey := Hot24hKey + ":tmp"
	n, err := s.rdb.ZUnionStore(ctx, tmpKey, &redis.ZStore{
		Keys:      keys,
		Weights:   weights,
		Aggregate: "SUM",
	}).Result()
	if err != nil {
		return err
	}
	if n == 0 {
		// 空榜时保留旧榜或直接跳过 rename，避免 RENAME 不存在的 tmpKey 报错
		return nil
	}
	// 只保留前 200 名热点
	_ = s.rdb.ZRemRangeByRank(ctx, tmpKey, 0, -201).Err()
	return s.rdb.Rename(ctx, tmpKey, Hot24hKey).Err()
}

func (s *service) Hot(ctx context.Context, userID int64, size int) ([]*note.NoteDTO, error) {
	if size <= 0 || size > 50 {
		size = 20
	}
	strIDs, err := s.rdb.ZRangeArgs(ctx, redis.ZRangeArgs{
		Key:   Hot24hKey,
		Start: 0,
		Stop:  int64(size - 1),
		Rev:   true,
	}).Result()
	if err != nil {
		return nil, err
	}
	if len(strIDs) == 0 {
		// 冷启动或首次查询实时尝试合并一次
		_ = s.Refresh24h(ctx)
		strIDs, err = s.rdb.ZRangeArgs(ctx, redis.ZRangeArgs{
			Key:   Hot24hKey,
			Start: 0,
			Stop:  int64(size - 1),
			Rev:   true,
		}).Result()
		if err != nil {
			return nil, err
		}
	}
	if len(strIDs) == 0 {
		return []*note.NoteDTO{}, nil
	}
	ids := make([]int64, 0, len(strIDs))
	for _, s2 := range strIDs {
		if id, err := strconv.ParseInt(s2, 10, 64); err == nil {
			ids = append(ids, id)
		}
	}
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
	s.notes.FillUserStatus(ctx, userID, out)
	return out, nil
}

func (s *service) StartScheduler(ctx context.Context, interval time.Duration) {
	if interval <= 0 {
		interval = 5 * time.Minute
	}
	if err := s.Refresh24h(ctx); err != nil {
		slog.Warn("initial rank refresh failed", "err", err)
	}
	go func() {
		tk := time.NewTicker(interval)
		defer tk.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-tk.C:
				if err := s.Refresh24h(ctx); err != nil {
					slog.Warn("rank refresh failed", "err", err)
				}
			}
		}
	}()
}
