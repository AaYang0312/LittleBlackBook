package cache

import (
	"context"
	"errors"
	"math/rand"
	"time"

	"xbs/internal/pkg/errs"
	"xbs/internal/pkg/metrics"

	"github.com/allegro/bigcache/v3"
	"github.com/redis/go-redis/v9"
	"golang.org/x/sync/singleflight"
)

const (
	notFoundTTL       = 30 * time.Second
	l1TTL             = 30 * time.Second
	invalidateChannel = "cache:invalidate"
)

type Cache struct {
	rdb *redis.Client
	l1  *bigcache.BigCache
	g   singleflight.Group
}

func New(rdb *redis.Client) *Cache {
	cfg := bigcache.DefaultConfig(l1TTL)
	cfg.CleanWindow = 10 * time.Second
	cfg.HardMaxCacheSize = 64 // MB
	cfg.Verbose = false
	l1, _ := bigcache.New(context.Background(), cfg)

	c := &Cache{rdb: rdb, l1: l1}
	if rdb != nil && l1 != nil {
		go c.listenInvalidations()
	}
	return c
}

func (c *Cache) listenInvalidations() {
	sub := c.rdb.Subscribe(context.Background(), invalidateChannel)
	defer sub.Close()
	for msg := range sub.Channel() {
		if c.l1 != nil {
			_ = c.l1.Delete(msg.Payload)
		}
	}
}

// Invalidate 同时删除 L1 与 L2 缓存，并通过 Redis Pub/Sub 通知其他实例清理 L1。
func (c *Cache) Invalidate(ctx context.Context, key string) {
	if c.l1 != nil {
		_ = c.l1.Delete(key)
	}
	if c.rdb != nil {
		_ = c.rdb.Del(ctx, key).Err()
		_ = c.rdb.Publish(ctx, invalidateChannel, key).Err()
	}
}

// GetOrLoad 二级缓存读路径：
// L1(BigCache) → 空值标记防穿透 → L2(Redis) → singleflight 回源 DB → 写 L2(加随机抖动防雪崩) + L1。
func (c *Cache) GetOrLoad(ctx context.Context, key string, ttl time.Duration, load func(ctx2 context.Context) (string, error)) (string, error) {
	if c.l1 != nil {
		if b, err := c.l1.Get(key); err == nil {
			metrics.CacheHits.WithLabelValues("l1").Inc()
			return string(b), nil
		}
	}

	if c.rdb != nil {
		if n, _ := c.rdb.Exists(ctx, key+":notfound").Result(); n > 0 {
			metrics.CacheHits.WithLabelValues("notfound").Inc()
			return "", errs.ErrNoteNotFound
		}
		if v, err := c.rdb.Get(ctx, key).Result(); err == nil {
			metrics.CacheHits.WithLabelValues("l2").Inc()
			if c.l1 != nil {
				_ = c.l1.Set(key, []byte(v))
			}
			return v, nil
		}
	}

	v, err, _ := c.g.Do(key, func() (any, error) {
		s, err := load(ctx)
		if errors.Is(err, errs.ErrNoteNotFound) {
			if c.rdb != nil {
				_ = c.rdb.Set(ctx, key+":notfound", "1", notFoundTTL).Err()
			}
			return "", err
		}
		if err != nil {
			return "", err
		}
		if c.rdb != nil {
			jitter := time.Duration(rand.Int63n(int64(ttl / 5)))
			_ = c.rdb.Set(ctx, key, s, ttl+jitter).Err()
		}
		if c.l1 != nil {
			_ = c.l1.Set(key, []byte(s))
		}
		metrics.CacheHits.WithLabelValues("db").Inc()
		return s, nil
	})
	if err != nil {
		return "", err
	}
	return v.(string), nil
}
