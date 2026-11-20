// Package bloom 提供基于 Redis Bitmap 的分布式布隆过滤器。
// 多个 server 实例共享同一份 Redis 位图；判断不存在时 100% 拦截，防止缓存穿透。
package bloom

import (
	"context"
	"encoding/binary"
	"hash/fnv"
	"math"

	"github.com/redis/go-redis/v9"
)

type Filter struct {
	rdb *redis.Client
	key string
	m   uint64 // 位数组长度
	k   int    // hash 函数个数
}

// New 创建布隆过滤器：n 为预期元素数量，p 为目标误判率（如 0.001）。
func New(rdb *redis.Client, key string, n uint64, p float64) *Filter {
	if n == 0 {
		n = 1_000_000
	}
	if p <= 0 || p >= 1 {
		p = 0.001
	}
	m := uint64(math.Ceil(-float64(n) * math.Log(p) / (math.Ln2 * math.Ln2)))
	k := int(math.Ceil((float64(m) / float64(n)) * math.Ln2))
	if k < 1 {
		k = 1
	}
	return &Filter{rdb: rdb, key: key, m: m, k: k}
}

func (f *Filter) positions(id int64) []uint64 {
	var buf [8]byte
	binary.BigEndian.PutUint64(buf[:], uint64(id))

	h1 := fnv.New64a()
	_, _ = h1.Write(buf[:])
	a := h1.Sum64()

	h2 := fnv.New64()
	_, _ = h2.Write(buf[:])
	b := h2.Sum64() | 1 // 保证奇数，避免与偶数 m 产生周期退化

	pos := make([]uint64, f.k)
	for i := 0; i < f.k; i++ {
		pos[i] = (a + uint64(i)*b) % f.m
	}
	return pos
}

// Add 将单个 ID 写入布隆过滤器。
func (f *Filter) Add(ctx context.Context, id int64) error {
	if f == nil || f.rdb == nil {
		return nil
	}
	pipe := f.rdb.Pipeline()
	for _, pos := range f.positions(id) {
		pipe.SetBit(ctx, f.key, int64(pos), 1)
	}
	_, err := pipe.Exec(ctx)
	return err
}

// AddBatch 批量写入 ID（用于启动预热或定时重建）。
func (f *Filter) AddBatch(ctx context.Context, ids []int64) error {
	if f == nil || f.rdb == nil || len(ids) == 0 {
		return nil
	}
	const batch = 500
	for start := 0; start < len(ids); start += batch {
		end := min(start+batch, len(ids))
		pipe := f.rdb.Pipeline()
		for _, id := range ids[start:end] {
			for _, pos := range f.positions(id) {
				pipe.SetBit(ctx, f.key, int64(pos), 1)
			}
		}
		if _, err := pipe.Exec(ctx); err != nil {
			return err
		}
	}
	return nil
}

var mightContainLua = redis.NewScript(`
for i = 1, #ARGV do
	if redis.call('GETBIT', KEYS[1], ARGV[i]) == 0 then
		return 0
	end
end
return 1
`)

// MightContain 判断 ID 是否可能存在。返回 false 表示必然不存在；
// 若 Redis 异常则降级返回 true，避免误杀正常请求。
func (f *Filter) MightContain(ctx context.Context, id int64) bool {
	if f == nil || f.rdb == nil {
		return true
	}
	pos := f.positions(id)
	args := make([]any, len(pos))
	for i, p := range pos {
		args[i] = p
	}
	res, err := mightContainLua.Run(ctx, f.rdb, []string{f.key}, args...).Int64()
	if err != nil {
		return true // 降级放行
	}
	return res == 1
}

// Reset 清空并重建布隆过滤器（定期剔除已软删除的 ID）。
func (f *Filter) Reset(ctx context.Context, ids []int64) error {
	if f == nil || f.rdb == nil {
		return nil
	}
	if err := f.rdb.Del(ctx, f.key).Err(); err != nil {
		return err
	}
	return f.AddBatch(ctx, ids)
}
