package feed

import (
	"strconv"
	"xbs/internal/pkg/middleware"
	"xbs/internal/pkg/response"

	"github.com/gin-gonic/gin"
)

type Handler struct {
	svc Service
}

func NewHandler(svc Service) *Handler { return &Handler{svc: svc} }

// Following 关注页 Feed
// @Summary 关注页 Feed
// @Tags feed
// @Produce json
// @Security BearerAuth
// @Param cursor query string false "游标，形如 ts:noteId，取自上一页 next_cursor；首页留空"
// @Param size query int false "每页条数"
// @Success 200 {object} response.body
// @Router /feed/following [get]
func (h *Handler) Following(c *gin.Context) {
	size, _ := strconv.Atoi(c.DefaultQuery("size", "20"))
	page, err := h.svc.Following(c.Request.Context(), middleware.CurrentUserID(c), c.Query("cursor"), size)
	if err != nil {
		response.Fail(c, err)
		return
	}
	response.OK(c, page)
}
