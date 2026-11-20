package db

import (
	"time"

	"github.com/redis/go-redis/v9"
	"gorm.io/driver/mysql"
	"gorm.io/gorm"
)

func NewMySQL(dsn string) (*gorm.DB, error) {
	g, err := gorm.Open(mysql.Open(dsn), &gorm.Config{})
	if err != nil {
		return nil, err
	}
	sqlDB, err := g.DB()
	if err != nil {
		return nil, err
	}
	// 连接池上限必须低于 MySQL max_connections(默认 151)，
	// 否则高并发下连接数无限增长，直接报 Too many connections。
	sqlDB.SetMaxOpenConns(60)
	sqlDB.SetMaxIdleConns(30)
	sqlDB.SetConnMaxLifetime(30 * time.Minute)
	return g, nil
}

func NewRedis(addr, password string, db int) *redis.Client {
	return redis.NewClient(&redis.Options{Addr: addr, Password: password, DB: db, PoolSize: 200, MinIdleConns: 20})
}
