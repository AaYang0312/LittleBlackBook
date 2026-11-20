package main

import (
	"context"
	"encoding/json"
	"log/slog"
	"os"
	"time"
	"xbs/internal/feed"
	"xbs/internal/interaction"
	"xbs/internal/note"
	"xbs/internal/pkg/cache"
	"xbs/internal/pkg/config"
	"xbs/internal/pkg/db"
	"xbs/internal/pkg/metrics"
	"xbs/internal/pkg/mq"
	"xbs/internal/pkg/snowflake"
	"xbs/internal/user"
)

func main() {
	slog.SetDefault(slog.New(slog.NewJSONHandler(os.Stdout, nil)))
	cfg, err := config.Load("configs/config.yaml")
	if err != nil {
		slog.Error("load config", "err", err)
		os.Exit(1)
	}
	if err := snowflake.Init(cfg.Snowflake.Node); err != nil {
		slog.Error("init snowflake", "err", err)
		os.Exit(1)
	}
	gormDB, err := db.NewMySQL(cfg.MySQL.DSN)
	if err != nil {
		slog.Error("connect mysql", "err", err)
		os.Exit(1)
	}
	rdb := db.NewRedis(cfg.Redis.Addr, cfg.Redis.Password, cfg.Redis.DB)
	m, err := mq.New(cfg.Kafka.Brokers, cfg.Kafka.Group)
	if err != nil {
		slog.Error("connect kafka", "err", err)
		os.Exit(1)
	}
	defer m.Close()
	go func() { _ = metrics.Serve(":9101") }() // worker 指标 + pprof

	userSvc := user.NewService(user.NewRepository(gormDB), nil, cfg.JWT.Secret, time.Duration(cfg.JWT.ExpireHours)*time.Hour)
	noteSvc := note.NewService(note.NewRepository(gormDB), nil, nil, rdb, cache.New(rdb), userSvc)
	interactionSvc := interaction.NewService(interaction.NewRepository(gormDB), rdb, m, noteSvc, userSvc)

	if err := m.ConsumeBatch(mq.QueueLikeEvent, 500, 100*time.Millisecond, func(bodies [][]byte) error {
		evs := make([]mq.LikeEvent, 0, len(bodies))
		for _, body := range bodies {
			var ev mq.LikeEvent
			if err := json.Unmarshal(body, &ev); err != nil {
				return err // 坏消息重试 3 次后整批进 DLQ
			}
			evs = append(evs, ev)
		}
		return interactionSvc.ApplyLikeEventsBatch(context.Background(), evs)
	}); err != nil {
		slog.Error("consume like_event", "err", err)
		os.Exit(1)
	}
	slog.Info("worker started")
	feedSvc := feed.NewService(rdb, noteSvc, interactionSvc, cfg.Feed.InboxMax,
		feed.WithBigVThreshold(cfg.Feed.BigVThreshold), feed.WithOutboxMax(cfg.Feed.OutboxMax))
	if err := m.Consume(mq.QueueFeedFanout, func(body []byte) error {
		var ev mq.FanoutEvent
		if err := json.Unmarshal(body, &ev); err != nil {
			return err
		}
		return feedSvc.HandleFanout(context.Background(), ev)
	}); err != nil {
		slog.Error("consume feed_fanout", "err", err)
		os.Exit(1)
	}
	select {}
}

