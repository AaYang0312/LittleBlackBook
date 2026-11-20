package counter

import (
	"context"
	"errors"
	"fmt"
	"strconv"

	"github.com/redis/go-redis/v9"
)

const (
	KindLike    = "like"
	KindCollect = "collect"
	KindComment = "comment"
)

func CountKey(kind string, noteID int64) string  { return fmt.Sprintf("note:%s:count:%d", kind, noteID) }
func UsersKey(kind string, noteID int64) string  { return fmt.Sprintf("note:%s:users:%d", kind, noteID) }
func BitmapKey(kind string, noteID int64) string { return fmt.Sprintf("note:%s:bm:%d", kind, noteID) }

// toggleBitmapLua 原子执行 SETBIT 判重 + INCRBY 计数更新。
// 返回 1 表示状态发生变更，0 表示幂等无变更。
var toggleBitmapLua = redis.NewScript(`
local bmKey = KEYS[1]
local cntKey = KEYS[2]
local offset = tonumber(ARGV[1])
local val = tonumber(ARGV[2])
local delta = tonumber(ARGV[3])
local old = redis.call('SETBIT', bmKey, offset, val)
if old == val then
	return 0
end
redis.call('INCRBY', cntKey, delta)
return 1
`)

// ToggleBitmap 使用 Redis Bitmap 记录用户对笔记的互动状态（点赞/收藏），并原子更新计数。
// delta > 0 表示置 1，delta < 0 表示置 0；返回值 changed=true 表示状态确实发生变化（第一层幂等）。
func ToggleBitmap(ctx context.Context, rdb *redis.Client, kind string, userID, noteID int64, delta int) (bool, error) {
	if userID < 0 {
		return false, errors.New("invalid userID for bitmap offset")
	}
	val := 0
	if delta > 0 {
		val = 1
	}
	res, err := toggleBitmapLua.Run(ctx, rdb, []string{BitmapKey(kind, noteID), CountKey(kind, noteID)}, userID, val, delta).Int64()
	if err != nil {
		return false, err
	}
	return res == 1, nil
}

// BatchHasFlag 通过 Redis pipeline 批量查询 userID 对一组 noteID 的互动状态（GETBIT）。
func BatchHasFlag(ctx context.Context, rdb *redis.Client, kind string, userID int64, noteIDs []int64) (map[int64]bool, error) {
	out := make(map[int64]bool, len(noteIDs))
	if rdb == nil || userID <= 0 || len(noteIDs) == 0 {
		return out, nil
	}
	pipe := rdb.Pipeline()
	cmds := make([]*redis.IntCmd, len(noteIDs))
	for i, id := range noteIDs {
		cmds[i] = pipe.GetBit(ctx, BitmapKey(kind, id), userID)
	}
	if _, err := pipe.Exec(ctx); err != nil && !errors.Is(err, redis.Nil) {
		return nil, err
	}
	for i, id := range noteIDs {
		out[id] = cmds[i].Val() == 1
	}
	return out, nil
}

// Get 返回实时计数；Redis 无该 key 时返回 -1（调用方回落 DB 值）。
func Get(ctx context.Context, rdb *redis.Client, kind string, noteID int64) (int64, error) {
	v, err := rdb.Get(ctx, CountKey(kind, noteID)).Int64()
	if errors.Is(err, redis.Nil) {
		return -1, nil
	}
	return v, err
}

// MGetAll 一次 MGET 取一批笔记的点赞/收藏/评论计数。
// 返回的三个切片与 ids 等长；Redis 中不存在的 key 为 -1（调用方回落 DB 值）。
func MGetAll(ctx context.Context, rdb *redis.Client, ids []int64) (like, collect, comment []int64, err error) {
	n := len(ids)
	like, collect, comment = make([]int64, n), make([]int64, n), make([]int64, n)
	if n == 0 {
		return
	}
	keys := make([]string, 0, 3*n)
	for _, id := range ids {
		keys = append(keys, CountKey(KindLike, id), CountKey(KindCollect, id), CountKey(KindComment, id))
	}
	vals, err := rdb.MGet(ctx, keys...).Result()
	if err != nil {
		return nil, nil, nil, err
	}
	parse := func(v any) int64 {
		s, ok := v.(string)
		if !ok {
			return -1
		}
		x, e := strconv.ParseInt(s, 10, 64)
		if e != nil {
			return -1
		}
		return x
	}
	for i := 0; i < n; i++ {
		like[i], collect[i], comment[i] = parse(vals[3*i]), parse(vals[3*i+1]), parse(vals[3*i+2])
	}
	return
}
