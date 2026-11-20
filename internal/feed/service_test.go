package feed_test

import (
	"context"
	"fmt"
	"testing"
	"time"
	"xbs/internal/feed"
	"xbs/internal/note"
	"xbs/internal/pkg/db"
	"xbs/internal/pkg/mq"

	"github.com/alicebob/miniredis/v2"
	"github.com/redis/go-redis/v9"
)

// fakeFollows：fans = 被测作者的粉丝；counts = 各作者粉丝数；bigVs = 用户关注的大 V
type fakeFollows struct {
	fans      []int64
	followees []int64
	counts    map[int64]int64
	bigVs     []int64
}

func (f fakeFollows) FollowerIDs(context.Context, int64) ([]int64, error) { return f.fans, nil }
func (f fakeFollows) FolloweeIDs(context.Context, int64) ([]int64, error) { return f.followees, nil }
func (f fakeFollows) FollowerCount(_ context.Context, id int64) (int64, error) {
	return f.counts[id], nil
}
func (f fakeFollows) FollowedBigVs(context.Context, int64, int64) ([]int64, error) {
	return f.bigVs, nil
}

type fakeNotes struct {
	m        map[int64]*note.NoteDTO
	fallback []*note.NoteDTO // ListByAuthorsBefore 的返回
	gotSec   int64
	gotID    int64
}

func (f *fakeNotes) BatchByIDs(_ context.Context, ids []int64) ([]*note.NoteDTO, error) {
	var out []*note.NoteDTO
	for _, id := range ids {
		if d, ok := f.m[id]; ok {
			out = append(out, d)
		}
	}
	return out, nil
}
func (f *fakeNotes) ListByAuthorsBefore(_ context.Context, _ []int64, sec, id int64, size int) ([]*note.NoteDTO, error) {
	f.gotSec, f.gotID = sec, id
	if len(f.fallback) > size {
		return f.fallback[:size], nil
	}
	return f.fallback, nil
}

func mkNotes(ids ...int64) *fakeNotes {
	m := map[int64]*note.NoteDTO{}
	for _, id := range ids {
		m[id] = &note.NoteDTO{ID: id}
	}
	return &fakeNotes{m: m}
}

func zrange(t *testing.T, rdb *redis.Client, key string) []string {
	t.Helper()
	ids, err := rdb.ZRangeArgs(context.Background(), redis.ZRangeArgs{Key: key, Start: 0, Stop: -1, Rev: true}).Result()
	if err != nil {
		t.Fatal(err)
	}
	return ids
}

func ids(p *feed.Page) []int64 {
	out := make([]int64, 0, len(p.List))
	for _, n := range p.List {
		out = append(out, n.ID)
	}
	return out
}

func eq(a, b []int64) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if a[i] != b[i] {
			return false
		}
	}
	return true
}

func TestHandleFanoutWritesInboxesAndOutbox(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	svc := feed.NewService(rdb, mkNotes(), fakeFollows{fans: []int64{11, 22, 33}}, 500)
	if err := svc.HandleFanout(context.Background(), mq.FanoutEvent{NoteID: 100, AuthorID: 1, Ts: 1700000000000}); err != nil {
		t.Fatal(err)
	}
	for _, fan := range []int64{11, 22, 33} {
		if got := zrange(t, rdb, feed.InboxKey(fan)); len(got) != 1 || got[0] != "100" {
			t.Fatalf("fan %d inbox=%v", fan, got)
		}
	}
	if got := zrange(t, rdb, feed.OutboxKey(1)); len(got) != 1 || got[0] != "100" {
		t.Fatalf("outbox=%v", got)
	}
}

func TestHandleFanoutTrimsInbox(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	svc := feed.NewService(rdb, mkNotes(), fakeFollows{fans: []int64{11}}, 5)
	for i := int64(1); i <= 8; i++ {
		if err := svc.HandleFanout(context.Background(), mq.FanoutEvent{NoteID: i, AuthorID: 1, Ts: i}); err != nil {
			t.Fatal(err)
		}
	}
	if got := zrange(t, rdb, feed.InboxKey(11)); len(got) != 5 || got[0] != "8" || got[4] != "4" {
		t.Fatalf("trimmed inbox=%v", got)
	}
}

// 大 V（粉丝数 >= 阈值）：只写 outbox，不写任何粉丝 inbox（杜绝写放大）。
func TestHandleFanoutBigVSkipsInboxes(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	f := fakeFollows{fans: []int64{11, 22}, counts: map[int64]int64{1: 100000}}
	svc := feed.NewService(rdb, mkNotes(), f, 500, feed.WithBigVThreshold(100000))
	if err := svc.HandleFanout(context.Background(), mq.FanoutEvent{NoteID: 100, AuthorID: 1, Ts: 1700000000000}); err != nil {
		t.Fatal(err)
	}
	if got := zrange(t, rdb, feed.InboxKey(11)); len(got) != 0 {
		t.Fatalf("bigv must not write inbox, got %v", got)
	}
	if got := zrange(t, rdb, feed.OutboxKey(1)); len(got) != 1 {
		t.Fatalf("outbox=%v", got)
	}
}

func TestFollowingOrderAndSkipDeleted(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	ctx := context.Background()
	rdb.ZAdd(ctx, feed.InboxKey(7),
		redis.Z{Score: 3, Member: 103}, redis.Z{Score: 2, Member: 102}, redis.Z{Score: 1, Member: 101})
	svc := feed.NewService(rdb, mkNotes(101, 103), fakeFollows{}, 500) // 102 已被删除
	p, err := svc.Following(ctx, 7, "", 20)
	if err != nil {
		t.Fatal(err)
	}
	if !eq(ids(p), []int64{103, 101}) || p.HasMore {
		t.Fatalf("got %v hasMore=%v", ids(p), p.HasMore)
	}
}

// 游标分页：逐页翻完得到完整、不重复、有序的序列，含同一毫秒并列的情况。
func TestFollowingCursorPagingWithTies(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	ctx := context.Background()
	var all []int64
	// id 1001..1010：每两条同一时间戳
	for i := 0; i < 10; i++ {
		id := int64(1001 + i)
		rdb.ZAdd(ctx, feed.InboxKey(7), redis.Z{Score: float64(1000 + i/2), Member: id})
		all = append(all, id)
	}
	svc := feed.NewService(rdb, mkNotes(all...), fakeFollows{}, 500)
	var got []int64
	cur := ""
	for page := 0; page < 10; page++ {
		p, err := svc.Following(ctx, 7, cur, 3)
		if err != nil {
			t.Fatal(err)
		}
		got = append(got, ids(p)...)
		if !p.HasMore {
			break
		}
		cur = p.NextCursor
	}
	want := make([]int64, 0, 10)
	for i := 9; i >= 0; i-- {
		want = append(want, int64(1001+i))
	}
	if !eq(got, want) {
		t.Fatalf("paged=%v want=%v", got, want)
	}
}

// 推拉归并：inbox（普通关注）与大 V outbox 按时间合并，翻页不重不漏。
func TestFollowingMergesInboxAndBigVOutbox(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	ctx := context.Background()
	rdb.ZAdd(ctx, feed.InboxKey(7), redis.Z{Score: 50, Member: 2005}, redis.Z{Score: 30, Member: 2003}, redis.Z{Score: 10, Member: 2001})
	rdb.ZAdd(ctx, feed.OutboxKey(99), redis.Z{Score: 40, Member: 3004}, redis.Z{Score: 20, Member: 3002})
	rdb.ZAdd(ctx, feed.OutboxKey(98), redis.Z{Score: 35, Member: 4000})
	f := fakeFollows{bigVs: []int64{99, 98}}
	svc := feed.NewService(rdb, mkNotes(2005, 2003, 2001, 3004, 3002, 4000), f, 500, feed.WithBigVThreshold(1000))
	var got []int64
	cur := ""
	for page := 0; page < 10; page++ {
		p, err := svc.Following(ctx, 7, cur, 2)
		if err != nil {
			t.Fatal(err)
		}
		got = append(got, ids(p)...)
		if !p.HasMore {
			break
		}
		cur = p.NextCursor
	}
	want := []int64{2005, 3004, 4000, 2003, 3002, 2001}
	if !eq(got, want) {
		t.Fatalf("merged=%v want=%v", got, want)
	}
}

// inbox 被修剪过且已翻到尽头 → 整页回源 MySQL，游标按秒/ID 透传。
func TestFollowingFallsBackWhenInboxTrimmed(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	ctx := context.Background()
	for i := 1; i <= 3; i++ { // inboxMax=3，已满 => 视为被修剪
		rdb.ZAdd(ctx, feed.InboxKey(7), redis.Z{Score: float64(i * 1000), Member: int64(500 + i)})
	}
	nt := mkNotes(501, 502, 503)
	nt.fallback = []*note.NoteDTO{{ID: 400, CreatedAt: time.Unix(0, 0)}}
	svc := feed.NewService(rdb, nt, fakeFollows{followees: []int64{1}}, 3)
	// 游标 = 最旧的一条 (1000ms, 501)：Redis 里已经没有更旧的了
	p, err := svc.Following(ctx, 7, "1000:501", 20)
	if err != nil {
		t.Fatal(err)
	}
	if !eq(ids(p), []int64{400}) {
		t.Fatalf("fallback result=%v", ids(p))
	}
	if nt.gotSec != 1 || nt.gotID != 501 {
		t.Fatalf("fallback cursor = (%d,%d)", nt.gotSec, nt.gotID)
	}
}

// inbox 没满（没被修剪过）→ 不回源，直接 has_more=false。
func TestFollowingNoFallbackWhenNotTrimmed(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	ctx := context.Background()
	rdb.ZAdd(ctx, feed.InboxKey(7), redis.Z{Score: 1000, Member: 501})
	nt := mkNotes(501)
	nt.fallback = []*note.NoteDTO{{ID: 999}}
	svc := feed.NewService(rdb, nt, fakeFollows{}, 500)
	p, err := svc.Following(ctx, 7, "1000:501", 20)
	if err != nil || len(p.List) != 0 || p.HasMore {
		t.Fatalf("p=%+v err=%v", p, err)
	}
}

func TestFollowingBadCursor(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	svc := feed.NewService(rdb, mkNotes(), fakeFollows{}, 500)
	for _, c := range []string{"abc", "1:x", "x:1", "-5:1"} {
		if _, err := svc.Following(context.Background(), 7, c, 20); err == nil {
			t.Fatalf("cursor %q should fail", c)
		}
	}
	_ = fmt.Sprint
}

func (f *fakeNotes) FillUserStatus(_ context.Context, _ int64, _ []*note.NoteDTO) {}
