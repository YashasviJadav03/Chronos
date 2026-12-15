# Development Environment

Recorded during initial repository setup (`2026-12-14`). Pin compatible dependency and container versions here as each phase is verified.

## Host & Hardware
- **OS**: Windows 11 (`10.0`, `amd64`)
- **CPU**: 16 logical processors
- **RAM**: ~15.65 GiB (`16,803,053,568` bytes)
- **Workspace Path**: `d:\Chronos` (Note: `SPEC.md` recommends WSL2 Ubuntu + Docker Desktop WSL integration for faster file operations; local Windows tools are also verified below.)

## Toolchain Versions
- **Java**: `21.0.9` (Oracle Corporation, `C:\Program Files\Java\jdk-21`)
- **Maven**: `3.9.6` (Maven wrapper `./mvnw` to be added in Phase 0)
- **Node.js**: `v22.20.0`
- **npm**: `11.5.1`
- **Docker**: `29.5.3` (build `d1c06ef`) — *On Windows with Docker Desktop 29.x, Testcontainers requires `DOCKER_HOST=npipe:////./pipe/dockerDesktopLinuxEngine` and `api.version=1.44` (configured in `pom.xml` Failsafe).*
- **Git**: `2.42.0.windows.2`

## Pinned Container & Dependency Versions
- **Spring Boot**: `3.4.3`
- **PostgreSQL (Docker)**: `postgres:16.6-alpine`
- **Testcontainers BOM**: `1.20.6`
- **React**: `19.0.0`
- **Vite**: `6.2.0` (`@vitejs/plugin-react` `4.3.4`)
