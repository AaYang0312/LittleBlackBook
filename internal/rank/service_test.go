package rank_test

import (
	"context"
	"testing"
	"time"
	"xbs/internal/note"
	"xbs/internal/pkg/db"
	"xbs/internal/rank"

	"github.com/alicebob/miniredis/v2"
	"github.com/redis/go-redis/v9"
)

type fakeNotes struct{ m map[int64]*note.NoteDTO }

func (f fakeNotes) BatchByIDs(_ context.Context, ids []int64) ([]*note.NoteDTO, error) {
	var out []*note.NoteDTO
	for _, id := range ids {
		if n, ok := f.m[id]; ok {
			out = append(out, n)
		}
	}
	return out, nil
}
func (f fakeNotes) FillUserStatus(context.Context, int64, []*note.NoteDTO) {}

func TestHotRankTimeDecayAndOrder(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	ctx := context.Background()

	// 当前小时笔记 101 得 10 分；5 小时前笔记 102 得 12 分（衰减系数 1/(1+0.5)=0.667 -> 8.0 < 10）
	now := time.Now()
	rdb.ZAdd(ctx, rank.BucketKey(now), redis.Z{Score: 10, Member: "101"})
	rdb.ZAdd(ctx, rank.BucketKey(now.Add(-5*time.Hour)), redis.Z{Score: 12, Member: "102"})

	svc := rank.NewService(rdb, fakeNotes{m: map[int64]*note.NoteDTO{
		101: {ID: 101, Title: "hot-now"},
		102: {ID: 102, Title: "old"},
	}})
	if err := svc.Refresh24h(ctx); err != nil {
		t.Fatal(err)
	}
	list, err := svc.Hot(ctx, 0, 10)
	if err != nil {
		t.Fatal(err)
	}
	if len(list) != 2 || list[0].ID != 101 || list[1].ID != 102 {
		t.Fatalf("unexpected rank order: %+v", list)
	}
}
