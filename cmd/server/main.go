// @title xhs-demo API
// @version 1.0
// @description 小红书 demo 后端：推模式 Feed + Redis 计数 + MQ 异步落库
// @host localhost:8080
// @BasePath /api/v1
// @securityDefinitions.apikey BearerAuth
// @in header
// @name Authorization
package main

import (
	"context"
	"log/slog"
	"os"
	"time"
	"xbs/internal/feed"
	"xbs/internal/interaction"
	"xbs/internal/note"
	"xbs/internal/pkg/bloom"
	"xbs/internal/pkg/cache"
	"xbs/internal/pkg/config"
	"xbs/internal/pkg/db"
	"xbs/internal/pkg/errs"
	"xbs/internal/pkg/metrics"
	"xbs/internal/pkg/middleware"
	"xbs/internal/pkg/mq"
	"xbs/internal/pkg/response"
	"xbs/internal/pkg/snowflake"
	"xbs/internal/pkg/storage"
	"xbs/internal/rank"
	"xbs/internal/user"

	_ "xbs/docs/swagger"
	"github.com/gin-gonic/gin"
	ginSwagger "github.com/swaggo/gin-swagger"
	swaggerFiles "github.com/swaggo/files"
)

func main() {
	slog.SetDefault(slog.New(slog.NewJSONHandler(os.Stdout, nil)))
	cfg, err := config.Load("configs/config.yaml")
	if err != nil {
		slog.Error("加载配置文件出错", "err", err)
		os.Exit(1)
	}
	gormDB, err := db.NewMySQL(cfg.MySQL.DSN)
	if err != nil {
		slog.Error("连接MySQL出错", "err", err)
		os.Exit(1)
	}
	rdb := db.NewRedis(cfg.Redis.Addr, cfg.Redis.Password, cfg.Redis.DB)
	r := gin.New()
	r.Use(middleware.RequestID(), middleware.Logger(), gin.Recovery(), metrics.GinMiddleware())
	go func() { _ = metrics.Serve(":9100") }() // /metrics + pprof
	r.GET("healthz", func(c *gin.Context) {
		sqlDB, _ := gormDB.DB()
		if err := sqlDB.Ping(); err != nil {
			response.Fail(c, errs.ErrInternal)
			return
		}
		if err := rdb.Ping(c.Request.Context()).Err(); err != nil {
			response.Fail(c, errs.ErrInternal)
			return
		}
		response.OK(c, gin.H{"status": "ok"})
		//response.OK(c, gin.H{"status": "ok"})
	})
	r.GET("/swagger/*any", ginSwagger.WrapHandler(swaggerFiles.Handler))
	st, err := storage.NewMinIO(cfg.MinIO.Endpoint, cfg.MinIO.PublicEndpoint, cfg.MinIO.AccessKey, cfg.MinIO.SecretKey, cfg.MinIO.Bucket, cfg.MinIO.UseSSL)
	if err != nil {
		slog.Error("连接 MinIO", "err", err)
		os.Exit(1)
	}
	userSvc := user.NewService(user.NewRepository(gormDB), st, cfg.JWT.Secret, time.Duration(cfg.JWT.ExpireHours)*time.Hour)
	user.RegisterRoutes(r.Group("/api/v1"), user.NewHandler(userSvc), cfg.JWT.Secret)
	m, err := mq.New(cfg.Kafka.Brokers, cfg.Kafka.Group)
	if err != nil {
		slog.Error("连接 kafka", "err", err)
		os.Exit(1)
	}
	defer m.Close()
	if err := snowflake.Init(cfg.Snowflake.Node); err != nil {
		slog.Error("初始化 Snowflake", "err", err)
		os.Exit(1)
	}
	noteSvc := note.NewService(note.NewRepository(gormDB), st, m, rdb, cache.New(rdb), userSvc)
	bf := bloom.New(rdb, "bloom:notes", 1_000_000, 0.001)
	noteSvc.SetBloom(bf)
	if ids, err := noteSvc.ListAllIDs(context.Background()); err == nil && len(ids) > 0 {
		t0 := time.Now()
		if err := bf.AddBatch(context.Background(), ids); err != nil {
			slog.Warn("warmup bloom failed", "err", err)
		} else {
			slog.Info("bloom warmed up", "count", len(ids), "cost", time.Since(t0).String())
		}
	}
	note.RegisterRoutes(r.Group("/api/v1"), note.NewHandler(noteSvc), cfg.JWT.Secret)
	interactionSvc := interaction.NewService(interaction.NewRepository(gormDB), rdb, m, noteSvc, userSvc)
	interaction.RegisterRoutes(r.Group("/api/v1"), interaction.NewHandler(interactionSvc), cfg.JWT.Secret)
	feedSvc := feed.NewService(rdb, noteSvc, interactionSvc, cfg.Feed.InboxMax,
		feed.WithBigVThreshold(cfg.Feed.BigVThreshold), feed.WithOutboxMax(cfg.Feed.OutboxMax))
	feed.RegisterRoutes(r.Group("/api/v1"), feed.NewHandler(feedSvc), cfg.JWT.Secret)
	rankSvc := rank.NewService(rdb, noteSvc)
	interactionSvc.SetRankRecorder(rankSvc)
	rankSvc.StartScheduler(context.Background(), 5*time.Minute)
	rank.RegisterRoutes(r.Group("/api/v1"), rank.NewHandler(rankSvc), cfg.JWT.Secret)
	if err := r.Run(cfg.Server.Addr); err != nil {
		slog.Error("server exit", "err", err)
	}
}

