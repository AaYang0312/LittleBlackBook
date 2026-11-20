// seed 造压测数据：用户、幂律分布的关注关系（含若干大 V）、笔记。
// 用法：go run ./cmd/seed -users 1000000 -notes 1000000 -bigv 5 -bigv-fans 200000 -avg-follow 30
// 直接写 MySQL（多值 INSERT IGNORE），不经过 API / MQ / Redis。
package main

import (
	"database/sql"
	"flag"
	"fmt"
	"log"
	"math/rand"
	"strings"
	"time"

	"xbs/internal/pkg/config"
	"xbs/internal/pkg/snowflake"

	_ "github.com/go-sql-driver/mysql"
	"golang.org/x/crypto/bcrypt"
)

const batch = 2000

func main() {
	users := flag.Int("users", 100000, "用户总数")
	notes := flag.Int("notes", 100000, "笔记总数")
	bigv := flag.Int("bigv", 5, "大 V 数量（user id 1..bigv）")
	bigvFans := flag.Int("bigv-fans", 200000, "每个大 V 的粉丝数")
	avgFollow := flag.Int("avg-follow", 30, "普通用户平均关注数（幂律选择被关注者）")
	bigvNoteRatio := flag.Float64("bigv-note-ratio", 0.05, "大 V 笔记占比")
	cfgPath := flag.String("config", "configs/config.yaml", "配置文件")
	seed := flag.Int64("seed", 42, "随机种子，保证数据可复现")
	flag.Parse()

	if *bigvFans > *users-*bigv {
		*bigvFans = *users - *bigv
	}
	cfg, err := config.Load(*cfgPath)
	if err != nil {
		log.Fatal(err)
	}
	db, err := sql.Open("mysql", cfg.MySQL.DSN)
	if err != nil {
		log.Fatal(err)
	}
	defer db.Close()
	if err := snowflake.Init(cfg.Snowflake.Node); err != nil {
		log.Fatal(err)
	}
	rng := rand.New(rand.NewSource(*seed))
	t0 := time.Now()

	// 1. users（统一密码 123456，只算一次 bcrypt）
	hash, _ := bcrypt.GenerateFromPassword([]byte("123456"), bcrypt.MinCost)
	bulk(db, "INSERT IGNORE INTO users (id,username,password_hash,nickname) VALUES ", "(?,?,?,?)", *users, 4,
		func(i int) []any {
			id := int64(i + 1)
			return []any{id, fmt.Sprintf("u%d", id), string(hash), fmt.Sprintf("user%d", id)}
		})
	log.Printf("users done: %d (%s)", *users, time.Since(t0))

	// 2. follows
	// 大 V 粉丝：从非大 V 用户里取前 bigvFans 个
	for v := 1; v <= *bigv; v++ {
		bulk(db, "INSERT IGNORE INTO follows (follower_id,followee_id) VALUES ", "(?,?)", *bigvFans, 2,
			func(i int) []any { return []any{int64(*bigv + 1 + i), int64(v)} })
	}
	log.Printf("bigv follows done (%s)", time.Since(t0))
	// 普通关注：Zipf 选被关注者，制造长尾
	zipf := rand.NewZipf(rng, 1.1, 10, uint64(*users-1))
	total := (*users - *bigv) * *avgFollow
	type pair struct{ a, b int64 }
	pairs := make([]pair, total)
	for i := range pairs {
		follower := int64(*bigv + 1 + rng.Intn(*users-*bigv))
		followee := int64(zipf.Uint64()) + 1
		if followee == follower {
			followee = followee%int64(*users) + 1
		}
		pairs[i] = pair{follower, followee}
	}
	bulk(db, "INSERT IGNORE INTO follows (follower_id,followee_id) VALUES ", "(?,?)", total, 2,
		func(i int) []any { return []any{pairs[i].a, pairs[i].b} })
	log.Printf("follows done: %d (%s)", total+*bigv**bigvFans, time.Since(t0))

	// 3. notes：创建时间在过去 30 天内均匀分布，保证时间戳游标有区分度
	now := time.Now()
	bigvNotes := int(float64(*notes) * *bigvNoteRatio)
	bulk(db, "INSERT IGNORE INTO notes (id,user_id,title,content,cover_url,images,created_at) VALUES ", "(?,?,?,?,?,?,?)", *notes, 7,
		func(i int) []any {
			var uid int64
			if i < bigvNotes && *bigv > 0 {
				uid = int64(rng.Intn(*bigv) + 1)
			} else {
				uid = int64(*bigv + 1 + rng.Intn(*users-*bigv))
			}
			ts := now.Add(-time.Duration(rng.Int63n(30*24*3600)) * time.Second)
			cover := fmt.Sprintf("http://localhost/img/%d.jpg", i%100)
			return []any{snowflake.NextID(), uid, fmt.Sprintf("note-%d", i), "bench content", cover, fmt.Sprintf(`["%s"]`, cover), ts}
		})
	log.Printf("notes done: %d (%s)", *notes, time.Since(t0))
	log.Println("seed finished")
}

// bulk 按 batch 拼多值 INSERT。
func bulk(db *sql.DB, prefix, ph string, n, cols int, row func(i int) []any) {
	for start := 0; start < n; start += batch {
		end := min(start+batch, n)
		var sb strings.Builder
		sb.WriteString(prefix)
		args := make([]any, 0, (end-start)*cols)
		for i := start; i < end; i++ {
			if i > start {
				sb.WriteByte(',')
			}
			sb.WriteString(ph)
			args = append(args, row(i)...)
		}
		if _, err := db.Exec(sb.String(), args...); err != nil {
			log.Fatalf("batch %d: %v", start, err)
		}
	}
}
