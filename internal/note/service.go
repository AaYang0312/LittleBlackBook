package note

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"path"
	"time"
	"xbs/internal/pkg/bloom"
	"xbs/internal/pkg/cache"
	"xbs/internal/pkg/metrics"
	"xbs/internal/pkg/counter"
	"xbs/internal/pkg/errs"
	"xbs/internal/pkg/mq"
	"xbs/internal/pkg/snowflake"
	"xbs/internal/pkg/storage"
	"xbs/internal/user"

	"github.com/redis/go-redis/v9"
	"gorm.io/gorm"
)

type Service interface {
	Publish(ctx context.Context, userID int64, title, content string, images []string) (*Note, error)
	Detail(ctx context.Context, id int64) (*NoteDTO, error)
	BatchByIDs(ctx context.Context, ids []int64) ([]*NoteDTO, error)
	Latest(ctx context.Context, cursor int64, size int) (*Page, error)
	UploadImage(ctx context.Context, userID int64, reader io.Reader, size int64, filename string) (string, error)
	Delete(ctx context.Context, id, userID int64) error
	AddCountDelta(ctx context.Context, id int64, field string, delta int) error
	ListAllIDs(ctx context.Context) ([]int64, error)
	SetCounts(ctx context.Context, id int64, like, collect, comment int64) error
	SetBloom(bf *bloom.Filter)
	ListByUser(ctx context.Context, userID, cursor int64, size int) (*Page, error)
	// ListByAuthorsBefore 关注页回源：多作者笔记，严格早于游标 (beforeSec, beforeID)。
	ListByAuthorsBefore(ctx context.Context, authorIDs []int64, beforeSec, beforeID int64, size int) ([]*NoteDTO, error)
	FillUserStatus(ctx context.Context, userID int64, dtos []*NoteDTO)
}

type UserLookup interface {
	BatchByIDs(ctx context.Context, ids []int64) (map[int64]*user.Author, error)
}

type service struct {
	repo  Repository
	st    storage.Storage
	m     *mq.MQ
	rdb   *redis.Client
	c     *cache.Cache
	users UserLookup
	bf    *bloom.Filter
}

func (s *service) SetBloom(bf *bloom.Filter) { s.bf = bf }

func NewService(repo Repository, st storage.Storage, m *mq.MQ, rdb *redis.Client, c *cache.Cache, users UserLookup) Service {
	return &service{repo: repo, st: st, m: m, rdb: rdb, c: c, users: users}
}
func (s *service) Publish(ctx context.Context, userID int64, title, content string, images []string) (*Note, error) {
	if title == "" || len(images) == 0 {
		return nil, errs.ErrParam
	}
	imgJSON, _ := json.Marshal(images)
	n := &Note{
		ID: snowflake.NextID(), UserID: userID, Title: title, Content: content,
		CoverURL: images[0], Images: string(imgJSON),
	}
	if err := s.repo.Create(ctx, n); err != nil {
		return nil, err
	}
	if s.bf != nil {
		_ = s.bf.Add(ctx, n.ID)
	}
	if s.m != nil {
		ev := mq.FanoutEvent{NoteID: n.ID, AuthorID: userID, Ts: time.Now().UnixMilli()}
		if err := s.m.Publish(ctx, mq.QueueFeedFanout, ev); err != nil {
			slog.Error("fanout publish failed", "note_id", n.ID, "err", err) // 不阻塞主流程
		}
	}
	return n, nil
}
func toDTO(n *Note) *NoteDTO {
	var imgs []string
	_ = json.Unmarshal([]byte(n.Images), &imgs)
	return &NoteDTO{
		ID: n.ID, UserID: n.UserID, Title: n.Title, Content: n.Content, CoverURL: n.CoverURL,
		Images: imgs, LikeCount: n.LikeCount, CollectCount: n.CollectCount,
		CommentCount: n.CommentCount, CreatedAt: n.CreatedAt,
	}
}

// overlayCounts 用 Redis 实时计数覆盖 DB 旧值；Redis 未初始化（-1）保留 DB 值。
func (s *service) overlayCounts(ctx context.Context, dto *NoteDTO) {
	if s.rdb == nil {
		return
	}
	if v, err := counter.Get(ctx, s.rdb, counter.KindLike, dto.ID); err == nil && v >= 0 {
		dto.LikeCount = v
	}
	if v, err := counter.Get(ctx, s.rdb, counter.KindCollect, dto.ID); err == nil && v >= 0 {
		dto.CollectCount = v
	}
	if v, err := counter.Get(ctx, s.rdb, counter.KindComment, dto.ID); err == nil && v >= 0 {
		dto.CommentCount = v
	}
}
// overlayCountsBatch 一次 MGET 覆盖一批 DTO 的计数（列表接口用，避免每条 3 次 RTT）。
func (s *service) overlayCountsBatch(ctx context.Context, dtos []*NoteDTO) {
	if s.rdb == nil || len(dtos) == 0 {
		return
	}
	ids := make([]int64, len(dtos))
	for i, d := range dtos {
		ids[i] = d.ID
	}
	like, collect, comment, err := counter.MGetAll(ctx, s.rdb, ids)
	if err != nil {
		return
	}
	for i, d := range dtos {
		if like[i] >= 0 {
			d.LikeCount = like[i]
		}
		if collect[i] >= 0 {
			d.CollectCount = collect[i]
		}
		if comment[i] >= 0 {
			d.CommentCount = comment[i]
		}
	}
}

func (s *service) ListByAuthorsBefore(ctx context.Context, authorIDs []int64, beforeSec, beforeID int64, size int) ([]*NoteDTO, error) {
	ns, err := s.repo.ListByAuthorsBefore(ctx, authorIDs, beforeSec, beforeID, size)
	if err != nil {
		return nil, err
	}
	out := make([]*NoteDTO, 0, len(ns))
	for _, n := range ns {
		out = append(out, toDTO(n))
	}
	s.overlayCountsBatch(ctx, out)
	s.enrichAuthors(ctx, out)
	return out, nil
}

func (s *service) Detail(ctx context.Context, id int64) (*NoteDTO, error) {
	if s.bf != nil && !s.bf.MightContain(ctx, id) {
		metrics.BloomIntercepted.Inc()
		return nil, errs.ErrNoteNotFound
	}
	key := fmt.Sprintf("note:cache:%d", id)
	raw, err := s.c.GetOrLoad(ctx, key, time.Hour, func(ctx context.Context) (string, error) {
		n, err := s.repo.FindByID(ctx, id)
		if errors.Is(err, gorm.ErrRecordNotFound) {
			return "", errs.ErrNoteNotFound
		}
		if err != nil {
			return "", err
		}
		// 缓存 DTO 而非 Note：Note.Images 等字段带 json:"-"（供 Publish 直接返回），
		// 直接序列化 Note 会在缓存往返中丢失这些字段。
		dto := toDTO(n)
		s.enrichAuthors(ctx, []*NoteDTO{dto})
		b, _ := json.Marshal(dto)
		return string(b), nil
	})
	if err != nil {
		return nil, err
	}
	var dto NoteDTO
	if err := json.Unmarshal([]byte(raw), &dto); err != nil {
		return nil, err
	}
	s.overlayCounts(ctx, &dto)
	return &dto, nil
}
func (s *service) BatchByIDs(ctx context.Context, ids []int64) ([]*NoteDTO, error) {
	ns, err := s.repo.BatchFindByIDs(ctx, ids)
	if err != nil {
		return nil, err
	}
	out := make([]*NoteDTO, 0, len(ns))
	for _, n := range ns {
		out = append(out, toDTO(n))
	}
	s.overlayCountsBatch(ctx, out)
	s.enrichAuthors(ctx, out)
	return out, nil
}
func (s *service) Latest(ctx context.Context, cursor int64, size int) (*Page, error) {
	if size <= 0 || size > 50 {
		size = 20
	}
	ns, err := s.repo.ListLatest(ctx, cursor, size)
	if err != nil {
		return nil, err
	}
	p := &Page{}
	if len(ns) > size {
		p.HasMore = true
		ns = ns[:size]
	}
	for _, n := range ns {
		p.List = append(p.List, toDTO(n))
	}
	s.overlayCountsBatch(ctx, p.List)
	if len(p.List) > 0 {
		p.NextCursor = p.List[len(p.List)-1].ID
	}
	s.enrichAuthors(ctx, p.List)
	return p, nil
}
func (s *service) UploadImage(ctx context.Context, userID int64, reader io.Reader, size int64, filename string) (string, error) {
	if size <= 0 || size > 10<<20 {
		return "", errs.ErrParam
	}
	objectName := fmt.Sprintf("%d/%d%s", userID, snowflake.NextID(), path.Ext(filename))
	return s.st.Upload(ctx, reader, size, objectName, "image/jpeg")
}
func (s *service) Delete(ctx context.Context, id, userID int64) error {
	if err := s.repo.SoftDelete(ctx, id, userID); err != nil {
		if errors.Is(err, gorm.ErrRecordNotFound) {
			return errs.ErrForbidden
		}
		return err
	}
	// 软删除后失效详情缓存，避免删除后仍能查到
	s.c.Invalidate(ctx, fmt.Sprintf("note:cache:%d", id))
	return nil
}
func (s *service) AddCountDelta(ctx context.Context, id int64, field string, delta int) error {
	return s.repo.AddCountDelta(ctx, id, field, delta)
}
func (s *service) ListAllIDs(ctx context.Context) ([]int64, error) { return s.repo.ListAllIDs(ctx) }
func (s *service) SetCounts(ctx context.Context, id int64, like, collect, comment int64) error {
	return s.repo.SetCounts(ctx, id, like, collect, comment)
}
func (s *service) enrichAuthors(ctx context.Context, dtos []*NoteDTO) {
	if s.users == nil {
		return
	}
	ids := make(map[int64]struct{}, len(dtos))
	for _, d := range dtos {
		if d.UserID > 0 {
			ids[d.UserID] = struct{}{}
		}
	}
	if len(ids) == 0 {
		return
	}
	list := make([]int64, 0, len(ids))
	for id := range ids {
		list = append(list, id)
	}
	authors, err := s.users.BatchByIDs(ctx, list)
	if err != nil {
		return
	}
	for _, d := range dtos {
		if a, ok := authors[d.UserID]; ok {
			d.Author = a
		}
	}
}

func (s *service) ListByUser(ctx context.Context, userID, cursor int64, size int) (*Page, error) {
	if size <= 0 || size > 50 {
		size = 20
	}
	ns, err := s.repo.ListByUser(ctx, userID, cursor, size)
	if err != nil {
		return nil, err
	}
	p := &Page{}
	if len(ns) > size {
		p.HasMore = true
		ns = ns[:size]
	}
	for _, n := range ns {
		p.List = append(p.List, toDTO(n))
	}
	s.overlayCountsBatch(ctx, p.List)
	s.enrichAuthors(ctx, p.List)
	if len(p.List) > 0 {
		p.NextCursor = p.List[len(p.List)-1].ID
	}
	return p, nil
}



// FillUserStatus 使用 Redis Bitmap pipeline 批量填充当前用户的点赞/收藏状态。
func (s *service) FillUserStatus(ctx context.Context, userID int64, dtos []*NoteDTO) {
	if s.rdb == nil || userID <= 0 || len(dtos) == 0 {
		return
	}
	ids := make([]int64, len(dtos))
	for i, d := range dtos {
		ids[i] = d.ID
	}
	liked, err1 := counter.BatchHasFlag(ctx, s.rdb, counter.KindLike, userID, ids)
	collected, err2 := counter.BatchHasFlag(ctx, s.rdb, counter.KindCollect, userID, ids)
	for _, d := range dtos {
		if err1 == nil {
			d.Liked = liked[d.ID]
		}
		if err2 == nil {
			d.Collected = collected[d.ID]
		}
	}
}