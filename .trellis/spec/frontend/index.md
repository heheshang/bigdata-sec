# Frontend Development Guidelines

> Best practices for frontend development in this project.

---

## Overview

This directory contains guidelines for the `bigdata-sec-web/` frontend project.

| Guide | Description | Status |
|-------|-------------|--------|
| [Architecture & Setup](./architecture-setup.md) | Project structure, tech stack, conventions | Drafted |

---

## Quick Reference

**Tech Stack**: Vue 3 + TypeScript + Vite + Element Plus + Pinia + Vue Router + Axios

**Key Contracts** (cross-layer with Java backend):
- `bigdata-sec-web/src/types/task.ts` ↔ `TaskVO.java`, `CreateTaskRequest.java`
- `bigdata-sec-web/src/types/report.ts` ↔ analysis_report table fields

**Development**: `pnpm dev` with Vite proxy forwarding `/api` → `http://localhost:8080`

**Production**: Docker Nginx container with `/api` reverse proxy to `api:8080`
