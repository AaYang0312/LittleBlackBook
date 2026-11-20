// Package metrics 暴露 Prometheus 指标与 pprof，用于压测归因。
package metrics

import (
	"net/http"
	"net/http/pprof"
	"strconv"
	"time"

	"github.com/gin-gonic/gin"
	"github.com/prometheus/client_golang/prometheus"
	"github.com/prometheus/client_golang/prometheus/promhttp"
)

var (
	httpDuration = prometheus.NewHistogramVec(prometheus.HistogramOpts{
		Name:    "xbs_http_request_duration_seconds",
		Help:    "HTTP 请求耗时",
		Buckets: []float64{.001, .002, .005, .01, .02, .05, .1, .2, .5, 1, 2},
	}, []string{"route", "method", "code"})

	// ConsumeTotal worker 消费计数，result=ok|fail
	ConsumeTotal = prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "xbs_mq_consume_total", Help: "MQ 消费条数",
	}, []string{"queue", "result"})

	// FanoutWrites feed 分发写入 Redis 的 inbox 次数（用于测推拉结合的写放大）
	FanoutWrites = prometheus.NewCounter(prometheus.CounterOpts{
		Name: "xbs_feed_fanout_writes_total", Help: "inbox 写入次数",
	})
	// FanoutSkippedBigV 因粉丝数超阈值而改走拉模式、跳过写 inbox 的笔记数
	FanoutSkippedBigV = prometheus.NewCounter(prometheus.CounterOpts{
		Name: "xbs_feed_fanout_skipped_bigv_total", Help: "大 V 笔记（拉模式）数",
	})
	// FanoutDuration 单条笔记分发耗时
	FanoutDuration = prometheus.NewHistogram(prometheus.HistogramOpts{
		Name: "xbs_feed_fanout_duration_seconds", Help: "单条笔记分发耗时",
		Buckets: prometheus.ExponentialBuckets(0.001, 2, 14),
	})

	// CacheHits 缓存命中分层（layer=l1|l2|db|notfound）
	CacheHits = prometheus.NewCounterVec(prometheus.CounterOpts{
		Name: "xbs_cache_hits_total", Help: "二级缓存各层命中次数",
	}, []string{"layer"})

	// BloomIntercepted 布隆过滤器拦截不存在 ID 的次数
	BloomIntercepted = prometheus.NewCounter(prometheus.CounterOpts{
		Name: "xbs_bloom_intercepted_total", Help: "布隆过滤器拦截次数",
	})
)

func init() {
	prometheus.MustRegister(httpDuration, ConsumeTotal, FanoutWrites, FanoutSkippedBigV, FanoutDuration, CacheHits, BloomIntercepted)
}

// GinMiddleware 记录路由模板（非原始路径，避免高基数）耗时。
func GinMiddleware() gin.HandlerFunc {
	return func(c *gin.Context) {
		start := time.Now()
		c.Next()
		route := c.FullPath()
		if route == "" {
			route = "unmatched"
		}
		httpDuration.WithLabelValues(route, c.Request.Method, strconv.Itoa(c.Writer.Status())).
			Observe(time.Since(start).Seconds())
	}
}

// Serve 在独立端口暴露 /metrics 与 /debug/pprof（不占用业务端口）。阻塞，请 go 调用。
func Serve(addr string) error {
	mux := http.NewServeMux()
	mux.Handle("/metrics", promhttp.Handler())
	mux.HandleFunc("/debug/pprof/", pprof.Index)
	mux.HandleFunc("/debug/pprof/profile", pprof.Profile)
	mux.HandleFunc("/debug/pprof/trace", pprof.Trace)
	return http.ListenAndServe(addr, mux)
}

