package rank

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

// Hot 24小时热点动态排行
// @Summary 热点动态排行
// @Tags rank
// @Produce json
// @Param size query int false "条数（默认20，最大50）"
// @Success 200 {object} response.body
// @Router /rank/hot [get]
func (h *Handler) Hot(c *gin.Context) {
	size, _ := strconv.Atoi(c.DefaultQuery("size", "20"))
	list, err := h.svc.Hot(c.Request.Context(), middleware.CurrentUserID(c), size)
	if err != nil {
		response.Fail(c, err)
		return
	}
	response.OK(c, list)
}
