// bench 压测工具（零依赖，可复现）。
//
//	go run ./cmd/bench -scenario following -c 200 -d 30s -users 2000
//
// 场景：
//
//	following   关注页翻页（-pages 指定翻页深度，按页分别统计延迟）
//	detail      热点笔记详情（Zipf 取自 /notes/latest 前 -hot 条）
//	like-burst  所有用户并发点赞同一条笔记（先 -users 个用户，各点一次）
//	notfound    随机不存在的笔记 ID（防穿透）
//	publish     发帖（-author 指定发帖用户 id，如大 V = 1）
//
// 前置：先 `go run ./cmd/seed`，造出的用户名为 u{id}，密码 123456。
package main

import (
	"bytes"
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"log"
	"math/rand"
	"net/http"
	"os"
	"sort"
	"sync"
	"sync/atomic"
	"time"
)

var (
	base     = flag.String("base", "http://localhost:8080/api/v1", "API 地址")
	scenario = flag.String("scenario", "following", "场景")
	conc     = flag.Int("c", 100, "并发数")
	dur      = flag.Duration("d", 30*time.Second, "持续时间")
	users    = flag.Int("users", 1000, "参与压测的用户数（取 id 为 bigv+1 起的普通用户）")
	firstUID = flag.Int("first-uid", 6, "第一个压测用户 id（跳过大 V）")
	pages    = flag.String("pages", "1,10,25", "following 场景翻页深度")
	pageSize = flag.Int("size", 20, "每页条数")
	hot      = flag.Int("hot", 100, "detail 场景热点笔记数")
	author   = flag.Int("author", 1, "publish 场景发帖用户 id")
	out      = flag.String("out", "", "把结果以 JSON 追加到该文件")
)

type result struct {
	Scenario  string  `json:"scenario"`
	Label     string  `json:"label"`
	Conc      int     `json:"concurrency"`
	Total     int64   `json:"total"`
	Errors    int64   `json:"errors"`
	QPS       float64 `json:"qps"`
	P50ms     float64 `json:"p50_ms"`
	P95ms     float64 `json:"p95_ms"`
	P99ms     float64 `json:"p99_ms"`
	MaxMs     float64 `json:"max_ms"`
	Timestamp string  `json:"ts"`
}

var client = &http.Client{Timeout: 10 * time.Second, Transport: &http.Transport{
	MaxIdleConns: 2000, MaxIdleConnsPerHost: 2000, MaxConnsPerHost: 0,
}}

func do(method, path, token string, body any) (int, []byte, error) {
	var rd io.Reader
	if body != nil {
		b, _ := json.Marshal(body)
		rd = bytes.NewReader(b)
	}
	req, _ := http.NewRequest(method, *base+path, rd)
	req.Header.Set("Content-Type", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
	}
	resp, err := client.Do(req)
	if err != nil {
		return 0, nil, err
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(resp.Body)
	return resp.StatusCode, b, nil
}

func login(uid int) string {
	_, b, err := do("POST", "/users/login", "", map[string]string{"username": fmt.Sprintf("u%d", uid), "password": "123456"})
	if err != nil {
		log.Fatal(err)
	}
	var r struct {
		Data struct {
			Token string `json:"token"`
		} `json:"data"`
	}
	_ = json.Unmarshal(b, &r)
	if r.Data.Token == "" {
		log.Fatalf("login u%d failed: %s", uid, b)
	}
	return r.Data.Token
}

func tokens(n, first int) []string {
	ts := make([]string, n)
	var wg sync.WaitGroup
	sem := make(chan struct{}, 32)
	for i := range ts {
		wg.Add(1)
		sem <- struct{}{}
		go func() {
			defer wg.Done()
			defer func() { <-sem }()
			ts[i] = login(first + i)
		}()
	}
	wg.Wait()
	return ts
}

// stat 收集一个 label 的延迟
type stat struct {
	mu   sync.Mutex
	lat  []time.Duration
	errs atomic.Int64
	kinds sync.Map // 错误类型 -> *atomic.Int64
}

func (s *stat) add(d time.Duration, ok bool) {
	if !ok {
		s.errs.Add(1)
	}
	s.mu.Lock()
	s.lat = append(s.lat, d)
	s.mu.Unlock()
}

func (s *stat) report(label string, elapsed time.Duration) result {
	sort.Slice(s.lat, func(i, j int) bool { return s.lat[i] < s.lat[j] })
	n := len(s.lat)
	q := func(p float64) float64 {
		if n == 0 {
			return 0
		}
		return float64(s.lat[min(int(float64(n)*p), n-1)].Microseconds()) / 1000
	}
	r := result{Scenario: *scenario, Label: label, Conc: *conc, Total: int64(n), Errors: s.errs.Load(),
		QPS: float64(n) / elapsed.Seconds(), P50ms: q(.5), P95ms: q(.95), P99ms: q(.99), MaxMs: q(1), Timestamp: time.Now().Format(time.RFC3339)}
	fmt.Printf("%-18s total=%-8d err=%-6d qps=%-9.1f p50=%.1fms p95=%.1fms p99=%.1fms max=%.1fms\n",
		label, r.Total, r.Errors, r.QPS, r.P50ms, r.P95ms, r.P99ms, r.MaxMs)
	r0 := r
	s.kinds.Range(func(k, v any) bool { fmt.Printf("    error %v: %d\n", k, v.(*atomic.Int64).Load()); return true })
	return r0
}

// run 并发执行 fn 直到 ctx 结束
func run(ctx context.Context, fn func(worker int)) {
	var wg sync.WaitGroup
	for w := 0; w < *conc; w++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for ctx.Err() == nil {
				fn(w)
			}
		}()
	}
	wg.Wait()
}

func timed(s *stat, f func() (int, error)) {
	t := time.Now()
	code, err := f()
	ok := err == nil && code == 200
	if !ok {
		k := fmt.Sprintf("http=%d", code)
		if err != nil {
			k = "neterr:" + err.Error()
			if len(k) > 80 {
				k = k[:80]
			}
		}
		v, _ := s.kinds.LoadOrStore(k, new(atomic.Int64))
		v.(*atomic.Int64).Add(1)
	}
	s.add(time.Since(t), ok)
}

func latestNoteIDs(n int) []int64 {
	var ids []int64
	cursor := int64(0)
	for len(ids) < n {
		_, b, err := do("GET", fmt.Sprintf("/notes/latest?size=50&cursor=%d", cursor), "", nil)
		if err != nil {
			log.Fatal(err)
		}
		var r struct {
			Data struct {
				List       []struct{ ID int64 `json:"id"` } `json:"list"`
				NextCursor int64                             `json:"next_cursor"`
			} `json:"data"`
		}
		_ = json.Unmarshal(b, &r)
		if len(r.Data.List) == 0 {
			break
		}
		for _, x := range r.Data.List {
			ids = append(ids, x.ID)
		}
		cursor = r.Data.NextCursor
	}
	if len(ids) == 0 {
		log.Fatal("no notes found, run seed first")
	}
	return ids
}

func main() {
	flag.Parse()
	var results []result
	ctx, cancel := context.WithTimeout(context.Background(), *dur)
	defer cancel()
	rngs := make([]*rand.Rand, *conc)
	for i := range rngs {
		rngs[i] = rand.New(rand.NewSource(int64(i) + 1))
	}

	switch *scenario {
	case "following":
		var ds []int
		for _, p := range splitInts(*pages) {
			ds = append(ds, p)
		}
		stats := map[int]*stat{}
		for _, d := range ds {
			stats[d] = &stat{}
		}
		ts := tokens(*users, *firstUID)
		start := time.Now()
		run(ctx, func(w int) {
			d := ds[rngs[w].Intn(len(ds))]
			tok := ts[rngs[w].Intn(len(ts))]
			timed(stats[d], func() (int, error) {
				code, _, err := do("GET", fmt.Sprintf("/feed/following?offset=%d&size=%d", (d-1)**pageSize, *pageSize), tok, nil)
				return code, err
			})
		})
		el := time.Since(start)
		for _, d := range ds {
			results = append(results, stats[d].report(fmt.Sprintf("page-%d", d), el))
		}
	case "detail":
		ids := latestNoteIDs(*hot)
		zipf := rand.NewZipf(rand.New(rand.NewSource(1)), 1.2, 1, uint64(len(ids)-1))
		var zmu sync.Mutex
		s := &stat{}
		start := time.Now()
		run(ctx, func(w int) {
			zmu.Lock()
			id := ids[zipf.Uint64()]
			zmu.Unlock()
			timed(s, func() (int, error) { code, _, err := do("GET", fmt.Sprintf("/notes/%d", id), "", nil); return code, err })
		})
		results = append(results, s.report("detail-hot", time.Since(start)))
	case "notfound":
		s := &stat{}
		start := time.Now()
		run(ctx, func(w int) {
			id := rngs[w].Int63n(1<<40) + 1 // 肯定不存在
			t := time.Now()
			code, _, err := do("GET", fmt.Sprintf("/notes/%d", id), "", nil)
			s.add(time.Since(t), err == nil && code == 404) // 404 才是预期
		})
		results = append(results, s.report("notfound", time.Since(start)))
	case "like-burst":
		ids := latestNoteIDs(1)
		ts := tokens(*users, *firstUID)
		var idx atomic.Int64
		s := &stat{}
		ctx2, cancel2 := context.WithCancel(context.Background())
		start := time.Now()
		run(ctx2, func(w int) {
			i := int(idx.Add(1)) - 1
			if i >= len(ts) {
				cancel2()
				return
			}
			timed(s, func() (int, error) {
				code, _, err := do("POST", fmt.Sprintf("/notes/%d/like", ids[0]), ts[i], nil)
				return code, err
			})
		})
		results = append(results, s.report("like-burst", time.Since(start)))
		fmt.Printf("note_id=%d  (压测后检查 MySQL Innodb_row_lock_* 与 worker 积压消化时间)\n", ids[0])
	case "publish":
		tok := login(*author)
		s := &stat{}
		start := time.Now()
		run(ctx, func(w int) {
			timed(s, func() (int, error) {
				code, _, err := do("POST", "/notes", tok, map[string]any{"title": "bench", "content": "bench", "images": []string{"http://localhost/img/1.jpg"}})
				return code, err
			})
		})
		results = append(results, s.report(fmt.Sprintf("publish-u%d", *author), time.Since(start)))
	default:
		log.Fatalf("unknown scenario %q", *scenario)
	}

	if *out != "" {
		f, err := os.OpenFile(*out, os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o644)
		if err != nil {
			log.Fatal(err)
		}
		defer f.Close()
		for _, r := range results {
			b, _ := json.Marshal(r)
			f.Write(append(b, '\n'))
		}
	}
}

func splitInts(s string) []int {
	var out []int
	n := 0
	has := false
	for _, ch := range s + "," {
		if ch == ',' {
			if has {
				out = append(out, n)
			}
			n, has = 0, false
			continue
		}
		n = n*10 + int(ch-'0')
		has = true
	}
	return out
}

