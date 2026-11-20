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

func CountKey(kind string, noteID int64) string { return fmt.Sprintf("note:%s:count:%d", kind, noteID) }
func UsersKey(kind string, noteID int64) string { return fmt.Sprintf("note:%s:users:%d", kind, noteID) }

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

