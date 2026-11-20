package cache_test

import (
	"context"
	"errors"
	"sync"
	"sync/atomic"
	"testing"
	"time"
	"xbs/internal/pkg/cache"
	"xbs/internal/pkg/db"
	"xbs/internal/pkg/errs"

	"github.com/alicebob/miniredis/v2"
)

func newMini(t *testing.T) *cache.Cache {
	mr := miniredis.RunT(t)
	return cache.New(db.NewRedis(mr.Addr(), "", 0))
}
func TestGetOrLoadSingleflight(t *testing.T) {
	c := newMini(t)
	var calls atomic.Int64
	load := func(context.Context) (string, error) {
		calls.Add(1)
		time.Sleep(50 * time.Millisecond)
		return "v", nil
	}
	var wg sync.WaitGroup
	for i := 0; i < 50; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			v, err := c.GetOrLoad(context.Background(), "k1", time.Minute, load)
			if err != nil {
				t.Errorf("got %q, %v", v, err)
			}
		}()
	}
	wg.Wait()
	if calls.Load() != 1 {
		t.Fatalf("singleflight broken, load called %d times", calls.Load())
	}
}
func TestGetOrLoadNotFoundMarker(t *testing.T) {
	c := newMini(t)
	var calls atomic.Int64
	load := func(context.Context) (string, error) {
		calls.Add(1)
		return "", errs.ErrNoteNotFound
	}
	for i := 0; i < 3; i++ {
		_, err := c.GetOrLoad(context.Background(), "k2", time.Minute, load)
		if !errors.Is(err, errs.ErrNoteNotFound) {
			t.Fatalf("want ErrNoteNotFound, got %v", err)
		}
	}
	if calls.Load() != 1 {
		t.Fatalf("notfound marker broken, load called %d times", calls.Load())
	}
}

func TestL1HitAndInvalidate(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	c := cache.New(rdb)
	var calls atomic.Int64
	load := func(context.Context) (string, error) {
		calls.Add(1)
		return "v1", nil
	}
	v, err := c.GetOrLoad(context.Background(), "k_l1", time.Minute, load)
	if err != nil || v != "v1" {
		t.Fatalf("v=%q err=%v", v, err)
	}
	// 清空 Redis（模拟 L2 不可用或未命中），仍应命中 L1 本地缓存
	mr.FlushAll()
	v, err = c.GetOrLoad(context.Background(), "k_l1", time.Minute, load)
	if err != nil || v != "v1" || calls.Load() != 1 {
		t.Fatalf("L1 miss: v=%q calls=%d err=%v", v, calls.Load(), err)
	}
	// 失效后再次加载应回源
	c.Invalidate(context.Background(), "k_l1")
	v, err = c.GetOrLoad(context.Background(), "k_l1", time.Minute, load)
	if err != nil || v != "v1" || calls.Load() != 2 {
		t.Fatalf("Invalidate failed: v=%q calls=%d err=%v", v, calls.Load(), err)
	}
}
