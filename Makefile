SHELL := /usr/bin/env bash
.DEFAULT_GOAL := help

.PHONY: help init up down logs ps smoke verify backend frontend

help: ## 사용 가능한 명령을 표시합니다.
	@awk 'BEGIN {FS = ":.*## "; printf "System Graph Viewer\n\n사용법: make <command>\n\n"} /^[a-zA-Z_-]+:.*## / {printf "  %-12s %s\n", $$1, $$2}' $(MAKEFILE_LIST)

init: ## 무작위 로컬 DB 비밀번호를 포함한 .env를 처음 한 번 생성합니다.
	@./scripts/init-local-env.sh

up: init ## 전체 로컬 스택을 빌드하고 백그라운드에서 시작합니다.
	@docker compose up --build --detach
	@frontend_port="$${FRONTEND_PORT:-$$(awk -F= '$$1 == \"FRONTEND_PORT\" { print $$2 }' .env)}"; \
		echo "System Graph Viewer: http://127.0.0.1:$$frontend_port"

down: ## 컨테이너를 중지합니다. 로컬 DB 볼륨은 보존합니다.
	@docker compose down

logs: ## 전체 스택의 로그를 이어서 표시합니다.
	@docker compose logs --follow

ps: ## 서비스 상태를 표시합니다.
	@docker compose ps

smoke: ## 실행 중인 Docker 스택의 HTTP 상태를 확인합니다.
	@./scripts/smoke.sh

verify: ## 백엔드 테스트, 프런트엔드 검사/빌드, Compose 구성을 검증합니다.
	@./scripts/verify.sh

backend: ## 개발용 Spring Boot 서버를 실행합니다.
	@./scripts/run-backend.sh

frontend: ## 개발용 Vite 서버를 실행합니다.
	@./scripts/run-frontend.sh
