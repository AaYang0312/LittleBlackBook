package mq

import (
	"context"
	"encoding/json"
	"errors"
	"log/slog"
	"net"
	"strconv"
	"sync"
	"time"

	"xbs/internal/pkg/metrics"

	"github.com/segmentio/kafka-go"
)

const (
	QueueFeedFanout    = "feed_fanout"
	QueueFeedFanoutDLQ = "feed_fanout.dlq"
	QueueLikeEvent     = "like_event"
	QueueLikeDLQ       = "like_event.dlq"
)

type FanoutEvent struct {
	NoteID   int64 `json:"note_id"`
	AuthorID int64 `json:"author_id"`
	Ts       int64 `json:"ts"` // 毫秒时间戳，ZSet score
}

type LikeEvent struct {
	Kind   string `json:"kind"` // "like" | "collect"
	NoteID int64  `json:"note_id"`
	UserID int64  `json:"user_id"`
	Delta  int    `json:"delta"` // +1 | -1
}

type MQ struct {
	brokers []string
	group   string
	writer  *kafka.Writer
	dlq     *kafka.Writer

	mu      sync.Mutex
	readers []*kafka.Reader
	cancel  context.CancelFunc
	ctx     context.Context
}

// New 创建基于 Kafka 的 MQ 客户端，并确保业务 topic 与 DLQ topic 存在。
func New(brokers []string, group string) (*MQ, error) {
	if len(brokers) == 0 {
		return nil, errors.New("kafka brokers empty")
	}
	if group == "" {
		group = "xbs-worker"
	}
	if err := ensureTopics(brokers[0], QueueFeedFanout, QueueFeedFanoutDLQ, QueueLikeEvent, QueueLikeDLQ); err != nil {
		return nil, err
	}
	ctx, cancel := context.WithCancel(context.Background())
	w := &kafka.Writer{
		Addr:                   kafka.TCP(brokers...),
		Balancer:               &kafka.Hash{}, // 同 key 进同一分区，保证同一 noteId 有序
		BatchTimeout:           5 * time.Millisecond,
		RequiredAcks:           kafka.RequireOne,
		AllowAutoTopicCreation: true,
	}
	dlq := &kafka.Writer{
		Addr:                   kafka.TCP(brokers...),
		BatchTimeout:           10 * time.Millisecond,
		RequiredAcks:           kafka.RequireOne,
		AllowAutoTopicCreation: true,
	}
	return &MQ{
		brokers: brokers,
		group:   group,
		writer:  w,
		dlq:     dlq,
		ctx:     ctx,
		cancel:  cancel,
	}, nil
}

func ensureTopics(addr string, topics ...string) error {
	var conn *kafka.Conn
	var err error
	for i := 0; i < 10; i++ {
		conn, err = kafka.Dial("tcp", addr)
		if err == nil {
			break
		}
		time.Sleep(500 * time.Millisecond)
	}
	if err != nil {
		return err
	}
	defer conn.Close()

	controller, err := conn.Controller()
	if err != nil {
		return err
	}
	cConn, err := kafka.Dial("tcp", net.JoinHostPort(controller.Host, strconv.Itoa(controller.Port)))
	if err != nil {
		return err
	}
	defer cConn.Close()

	cfgs := make([]kafka.TopicConfig, 0, len(topics))
	for _, t := range topics {
		cfgs = append(cfgs, kafka.TopicConfig{
			Topic:             t,
			NumPartitions:     4,
			ReplicationFactor: 1,
		})
	}
	return cConn.CreateTopics(cfgs...)
}

func (m *MQ) Publish(ctx context.Context, topic string, v any) error {
	return m.PublishKey(ctx, topic, "", v)
}

func (m *MQ) PublishKey(ctx context.Context, topic, key string, v any) error {
	b, err := json.Marshal(v)
	if err != nil {
		return err
	}
	var k []byte
	if key != "" {
		k = []byte(key)
	}
	return m.writer.WriteMessages(ctx, kafka.Message{
		Topic: topic,
		Key:   k,
		Value: b,
	})
}

func (m *MQ) newReader(topic string) *kafka.Reader {
	r := kafka.NewReader(kafka.ReaderConfig{
		Brokers:        m.brokers,
		GroupID:        m.group,
		Topic:          topic,
		MinBytes:       1,
		MaxBytes:       10e6,
		MaxWait:        50 * time.Millisecond,
		CommitInterval: 0, // 显式提交，保证至少一次（at-least-once）
		StartOffset:    kafka.FirstOffset,
	})
	m.mu.Lock()
	m.readers = append(m.readers, r)
	m.mu.Unlock()
	return r
}

// Consume 逐条消费 topic（用于 feed_fanout），进程内重试 3 次后仍失败则投递至 {topic}.dlq。
func (m *MQ) Consume(topic string, handler func(body []byte) error) error {
	r := m.newReader(topic)
	dlqTopic := topic + ".dlq"
	go func() {
		for {
			msg, err := r.FetchMessage(m.ctx)
			if err != nil {
				if m.ctx.Err() != nil {
					return
				}
				slog.Warn("kafka fetch error", "topic", topic, "err", err)
				time.Sleep(200 * time.Millisecond)
				continue
			}
			var hErr error
			for attempt := 1; attempt <= 3; attempt++ {
				if hErr = handler(msg.Value); hErr == nil {
					break
				}
				slog.Warn("consume retry", "topic", topic, "attempt", attempt, "err", hErr)
				time.Sleep(time.Duration(attempt) * 200 * time.Millisecond)
			}
			if hErr != nil {
				slog.Error("consume failed, send to dlq", "topic", topic, "err", hErr)
				_ = m.dlq.WriteMessages(context.Background(), kafka.Message{Topic: dlqTopic, Key: msg.Key, Value: msg.Value})
				metrics.ConsumeTotal.WithLabelValues(topic, "fail").Inc()
			} else {
				metrics.ConsumeTotal.WithLabelValues(topic, "ok").Inc()
			}
			_ = r.CommitMessages(m.ctx, msg)
		}
	}()
	return nil
}

// ConsumeBatch 攒批消费 topic：凑齐 maxBatch 条或等待 maxWait 后触发 handler，成功后统一提交 offset。
func (m *MQ) ConsumeBatch(topic string, maxBatch int, maxWait time.Duration, handler func(msgs [][]byte) error) error {
	if maxBatch <= 0 {
		maxBatch = 500
	}
	if maxWait <= 0 {
		maxWait = 100 * time.Millisecond
	}
	r := m.newReader(topic)
	dlqTopic := topic + ".dlq"
	go func() {
		for {
			// 阻塞等待批内第一条消息
			first, err := r.FetchMessage(m.ctx)
			if err != nil {
				if m.ctx.Err() != nil {
					return
				}
				slog.Warn("kafka batch fetch error", "topic", topic, "err", err)
				time.Sleep(200 * time.Millisecond)
				continue
			}
			batch := make([]kafka.Message, 1, maxBatch)
			batch[0] = first
			deadline := time.Now().Add(maxWait)
			for len(batch) < maxBatch {
				rem := time.Until(deadline)
				if rem <= 0 {
					break
				}
				fCtx, fCancel := context.WithTimeout(m.ctx, rem)
				msg, err := r.FetchMessage(fCtx)
				fCancel()
				if err != nil {
					break
				}
				batch = append(batch, msg)
			}

			bodies := make([][]byte, len(batch))
			for i, msg := range batch {
				bodies[i] = msg.Value
			}
			var hErr error
			for attempt := 1; attempt <= 3; attempt++ {
				if hErr = handler(bodies); hErr == nil {
					break
				}
				slog.Warn("batch consume retry", "topic", topic, "size", len(batch), "attempt", attempt, "err", hErr)
				time.Sleep(time.Duration(attempt) * 200 * time.Millisecond)
			}
			if hErr != nil {
				slog.Error("batch consume failed, send to dlq", "topic", topic, "size", len(batch), "err", hErr)
				dlqMsgs := make([]kafka.Message, len(batch))
				for i, msg := range batch {
					dlqMsgs[i] = kafka.Message{Topic: dlqTopic, Key: msg.Key, Value: msg.Value}
				}
				_ = m.dlq.WriteMessages(context.Background(), dlqMsgs...)
				metrics.ConsumeTotal.WithLabelValues(topic, "fail").Add(float64(len(batch)))
			} else {
				metrics.ConsumeTotal.WithLabelValues(topic, "ok").Add(float64(len(batch)))
			}
			_ = r.CommitMessages(m.ctx, batch...)
		}
	}()
	return nil
}

func (m *MQ) Close() error {
	m.cancel()
	m.mu.Lock()
	for _, r := range m.readers {
		_ = r.Close()
	}
	m.mu.Unlock()
	_ = m.dlq.Close()
	return m.writer.Close()
}
