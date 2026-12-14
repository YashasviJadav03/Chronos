.PHONY: up down test build demo

up:
	docker compose -f infra/compose.yaml up -d

down:
	docker compose -f infra/compose.yaml down

test:
	./mvnw verify
	cd frontend && npm ci && npm run build

build:
	./mvnw package -DskipTests
	cd frontend && npm run build

demo: up
	./mvnw -pl engine-api spring-boot:run
