up:
	docker compose -f deployments/docker-compose.yml up -d
down:
	docker compose -f deployments/docker-compose.yml down
run-server:
	go run ./cmd/server
run-worker:
	go run ./cmd/worker
test:
	go test ./...
swagger:
	swag init -g cmd/server/main.go -o docs/swagger

e2e:
	bash scripts/e2e.sh
seed:
	go run ./cmd/seed -users 100000 -notes 100000 -bigv 5 -bigv-fans 50000
bench-following:
	go run ./cmd/bench -scenario following -c 200 -d 30s -out docs/benchmark/results.jsonl
bench-detail:
	go run ./cmd/bench -scenario detail -c 200 -d 30s -out docs/benchmark/results.jsonl
bench-notfound:
	go run ./cmd/bench -scenario notfound -c 200 -d 30s -out docs/benchmark/results.jsonl
bench-like:
	go run ./cmd/bench -scenario like-burst -c 200 -users 5000 -out docs/benchmark/results.jsonl
bench-publish-bigv:
	go run ./cmd/bench -scenario publish -author 1 -c 20 -d 30s -out docs/benchmark/results.jsonl
