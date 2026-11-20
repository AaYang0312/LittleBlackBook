package middleware

import (
	"strings"
	"xbs/internal/pkg/errs"
	"xbs/internal/pkg/response"

	"github.com/gin-gonic/gin"
	"github.com/golang-jwt/jwt/v5"
)

const userIDKey = "userID"

func parseUID(c *gin.Context, secret string) (int64, bool) {
	tokenStr := strings.TrimSpace(strings.TrimPrefix(c.GetHeader("Authorization"), "Bearer"))
	if tokenStr == "" {
		return 0, false
	}
	claims := jwt.MapClaims{}
	t, err := jwt.ParseWithClaims(tokenStr, &claims, func(t *jwt.Token) (any, error) {
		return []byte(secret), nil
	})
	if err != nil || !t.Valid {
		return 0, false
	}
	uid, ok := claims["uid"].(float64)
	if !ok {
		return 0, false
	}
	return int64(uid), true
}

func JWTAuth(secret string) gin.HandlerFunc {
	return func(c *gin.Context) {
		uid, ok := parseUID(c, secret)
		if !ok {
			response.Fail(c, errs.ErrUnauthorized)
			c.Abort()
			return
		}
		c.Set(userIDKey, uid)
		c.Next()
	}
}

// OptionalJWTAuth 在公开接口上可选解析登录用户，未登录或无效 token 不拦截。
func OptionalJWTAuth(secret string) gin.HandlerFunc {
	return func(c *gin.Context) {
		if uid, ok := parseUID(c, secret); ok {
			c.Set(userIDKey, uid)
		}
		c.Next()
	}
}

func CurrentUserID(c *gin.Context) int64 {
	v, _ := c.Get(userIDKey)
	id, _ := v.(int64)
	return id
}
