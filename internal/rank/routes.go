package rank

import (
	"xbs/internal/pkg/middleware"

	"github.com/gin-gonic/gin"
)

func RegisterRoutes(rg *gin.RouterGroup, h *Handler, jwtSecret string) {
	opt := rg.Group("", middleware.OptionalJWTAuth(jwtSecret))
	opt.GET("/rank/hot", h.Hot)
}
