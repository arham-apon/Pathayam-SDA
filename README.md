# Pathayam

Event-driven microservice ride-sharing platform with a RAG-powered AI assistant.
SWE 4602 — Software Design & Architecture.

| Document | What it is |
|---|---|
| [PROJECT_PLAN.md](PROJECT_PLAN.md) | Architecture, stack, work division, defect analysis of the original proposal, timeline, git rules |
| [CONTRACTS.md](CONTRACTS.md) | The frozen cross-service contract — ports, JWT, error envelope, RabbitMQ routing keys, queues, and payloads, state machines, fare rules |
| [abidur_rahman_asif.md](abidur_rahman_asif.md) | **Package A** — Service Registry, API Gateway, Identity, Notification |
| [arham_apon_utsho.md](arham_apon_utsho.md) | **Package B** — Rider, Driver, WebSocket live tracking |
| [mustain_billah_taj.md](mustain_billah_taj.md) | **Package C** — Matching, Trip, Payment (the saga) |
| [arham_ibrahim_khan.md](arham_ibrahim_khan.md) | **Package D** — RAG Chatbot, Next.js frontend, integration |

## Team

| Name | ID | Package |
|---|---|---|
| Abidur Rahman Asig | 220042152 | A |
| Arham Apon Utsho | 220042153 | B |
| Arham Ibrahim Khan | 220042160 | D + integration |
| Mustain Billah Taj | 220042166 | C |

## How to work

1. Read [PROJECT_PLAN.md](PROJECT_PLAN.md) §5 (why the packages are independent) and §11 (git rules) once, together.
2. Everyone works only inside their own package's directories, in their own branch or fork.
3. Develop and test with `PATHAYAM_SECURITY_MODE=dev` — you never need another package running.
4. The contracts are frozen. If something in them is genuinely wrong, raise it with all four members and change it in [CONTRACTS.md](CONTRACTS.md) first, then in code.
5. Week 6: Khan merges everything and runs the end-to-end demo.

## `.gitignore` (put this at the repository root)

```gitignore
# build
target/
build/
node_modules/
.next/
dist/
__pycache__/
*.pyc
.venv/
venv/
.pytest_cache/
.coverage
htmlcov/

# env & secrets
.env
.env.local
*.pem
*.key

# IDE
.idea/
.vscode/
*.iml

# assistant tooling — must never reach the repository
.claude/
.cursor/
.aider*
CLAUDE.md
*.chatlog
transcripts/

# os
.DS_Store
Thumbs.db
```

## Before every push

```bash
git log --format='%an <%ae>%n%b' | grep -iE 'claude|anthropic|co-authored|generated with'
```

This must print nothing. The repository must read as the work of the four people above.
