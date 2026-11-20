package bloom_test

import (
	"context"
	"testing"
	"xbs/internal/pkg/bloom"
	"xbs/internal/pkg/db"

	"github.com/alicebob/miniredis/v2"
)

func TestBloomAddAndFalsePositiveRate(t *testing.T) {
	mr := miniredis.RunT(t)
	rdb := db.NewRedis(mr.Addr(), "", 0)
	ctx := context.Background()

	bf := bloom.New(rdb, "bloom:test", 10000, 0.001)
	ids := make([]int64, 2000)
	for i := range ids {
		ids[i] = int64(1000000 + i)
	}
	if err := bf.AddBatch(ctx, ids); err != nil {
		t.Fatal(err)
	}
	// 所有已写入的 ID 必须 100% 命中
	for _, id := range ids {
		if !bf.MightContain(ctx, id) {
			t.Fatalf("false negative for id=%d", id)
		}
	}
	// 测 2000 个未写入的 ID，误判率应远低于 1%
	fp := 0
	for i := 0; i < 2000; i++ {
		if bf.MightContain(ctx, int64(9000000+i)) {
			fp++
		}
	}
	rate := float64(fp) / 2000.0
	t.Logf("false positive count=%d/2000 rate=%.4f", fp, rate)
	if rate > 0.01 {
		t.Fatalf("false positive rate too high: %.4f", rate)
	}
}
