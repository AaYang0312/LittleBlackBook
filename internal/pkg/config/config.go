package config

import (
	"os"

	"gopkg.in/yaml.v3"
)

type Config struct {
	Server struct {
		Addr string `yaml:"addr"`
	} `yaml:"server"`
	MySQL struct {
		DSN string `yaml:"dsn"`
	} `yaml:"mysql"`
	Redis struct {
		Addr     string `yaml:"addr"`
		Password string `yaml:"password"`
		DB       int    `yaml:"db"`
	} `yaml:"redis"`
	RabbitMQ struct {
		URL string `yaml:"url"`
	} `yaml:"rabbitmq"`
	Kafka struct {
		Brokers []string `yaml:"brokers"`
		Group   string   `yaml:"group"`
	} `yaml:"kafka"`
	MinIO struct {
		Endpoint       string `yaml:"endpoint"`
		PublicEndpoint string `yaml:"public_endpoint"`
		AccessKey      string `yaml:"access_key"`
		SecretKey      string `yaml:"secret_key"`
		Bucket         string `yaml:"bucket"`
		UseSSL         bool   `yaml:"use_ssl"`
	} `yaml:"minio"`
	JWT struct {
		Secret      string `yaml:"secret"`
		ExpireHours int    `yaml:"expire_hours"`
	} `yaml:"jwt"`
	Feed struct {
		InboxMax      int   `yaml:"inbox_max"`
		OutboxMax     int64 `yaml:"outbox_max"`
		BigVThreshold int64 `yaml:"bigv_threshold"`
	} `yaml:"feed"`
	Snowflake struct {
		Node int64 `yaml:"node"`
	} `yaml:"snowflake"`
}

func Load(path string) (*Config, error) {
	b, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	var c Config
	if err := yaml.Unmarshal(b, &c); err != nil {
		return nil, err
	}
	return &c, nil
}

