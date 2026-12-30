# Spring AI RAG

A Proof of Concept (POC) demonstrating Retrieval-Augmented Generation (RAG) using Java 21, Spring Boot, Spring AI, OpenAI and PostgreSQL with pgvector.

## Overview

This project demonstrates how to build a document-based AI assistant that can answer user questions using information extracted from uploaded documents.

Users can upload PDF, DOCX, TXT and other supported document formats. The application extracts document content, splits it into chunks, generates embeddings and stores them in PostgreSQL using pgvector.

When a user asks a question, the application retrieves relevant document chunks and passes them to an OpenAI LLM through Spring AI ChatClient to generate an answer.

## Technology Stack

| Component | Technology |
|---|---|
| Language | Java 21 |
| Backend | Spring Boot |
| AI Framework | Spring AI 1.1.2 |
| LLM Provider | OpenAI |
| Chat Model | GPT-4o-mini |
| Embedding Model | text-embedding-3-small |
| Vector Database | PostgreSQL + pgvector |
| Document Processing | Apache Tika |
| Text Splitting | Spring AI TokenTextSplitter |
| Build Tool | Maven |
| API Testing | Postman |
| Containerization | Docker Compose |

## Architecture

```text
                Document Upload
                      |
                      v
             Spring Boot REST API
                      |
                      v
              Tika Document Reader
                      |
                      v
               Text Extraction
                      |
                      v
               TokenTextSplitter
                      |
                      v
               Embedding Model
                      |
                      v
              PostgreSQL + pgvector
                      |
                      |
                User Question
                      |
                      v
              Spring Boot REST API
                      |
                      v
              Vector Similarity Search
                      |
                      v
              Retrieved Documents
                      |
                      v
                Spring AI ChatClient
                      |
                      v
                 OpenAI LLM
                      |
                      v
                 Final Answer
```

## Key Features

### 1. Document Upload and Extraction
- Upload documents through REST API.
- Extract content using Spring AI TikaDocumentReader.
- Support PDF, DOC, DOCX, TXT, PPT and PPTX formats.

### 2. Document Chunking
- Split extracted documents using TokenTextSplitter.
- Experiment with different chunk sizes.
- Prepare smaller document sections for embedding generation.

### 3. Embedding Generation
- Integrate OpenAI embedding model.
- Convert text into numerical vector representations.
- Use 1536-dimensional embeddings with text-embedding-3-small.

### 4. Vector Storage
- Store document content and embeddings in PostgreSQL.
- Use pgvector for vector similarity search.
- Integrate through Spring AI VectorStore abstraction.

### 5. Semantic Search
- Convert user queries into embeddings.
- Retrieve semantically similar document chunks.
- Return relevant documents from pgvector.

### 6. RAG with ChatClient
- Retrieve relevant document context.
- Inject retrieved context into the LLM prompt.
- Generate answers grounded in uploaded documents.
- Instruct the model to acknowledge when context is insufficient.

## Project Structure

```text
spring-ai-rag/
│
├── src/
│   ├── main/
│   │   ├── java/com/learning/rag/
│   │   │   ├── controller/
│   │   │   │   ├── EmbeddingController.java
│   │   │   │   ├── DocumentUploadController.java
│   │   │   │   └── RagController.java
│   │   │   │
│   │   │   ├── service/
│   │   │   │   ├── EmbeddingService.java
│   │   │   │   ├── DocumentIngestionService.java
│   │   │   │   ├── DocumentChunkingService.java
│   │   │   │   └── RagService.java
│   │   │   │
│   │   │   └── dto/
│   │   │       ├── EmbeddingRequest.java
│   │   │       └── RagRequest.java
│   │   │
│   │   └── resources/
│   │       └── application.yml
│   │
│   └── test/
│
├── init/
│   └── 01-enable-pgvector.sql
│
├── docker-compose.yml
├── pom.xml
└── README.md
```

## Prerequisites

- Java 21
- Maven
- Docker Desktop
- IntelliJ IDEA
- OpenAI API key
- Postman

## Setup Instructions

### 1. Clone the repository

```bash
git clone https://github.com/Diluwar-90/spring-ai-rag.git
cd spring-ai-rag
```

### 2. Start PostgreSQL with pgvector

```bash
docker compose up -d
```

Database configuration:

| Property | Value |
|---|---|
| Database | rag_demo |
| Username | rag_user |
| Password | rag_password |
| Host | localhost |
| Port | 5434 |

### 3. Configure OpenAI API key

Set the following environment variable in your IDE run configuration:

```text
OPENAI_API_KEY=your_openai_api_key
```

Do not commit API keys to the repository.

### 4. Run the application

Using IntelliJ IDEA, run the Spring Boot main application class.

Alternatively:

```bash
mvn spring-boot:run
```

Application URL:

```text
http://localhost:8080
```

## REST API Endpoints

### 1. Generate Embedding

**POST** `/api/embeddings/generate`

Request:

```json
{
  "text": "Spring AI provides integration with large language models."
}
```

Purpose: Generate an embedding and return its vector dimensions.

### 2. Store Text in Vector Database

**POST** `/api/embeddings/store`

Request:

```json
{
  "text": "Spring AI supports RAG using PostgreSQL pgvector."
}
```

Purpose: Generate and store the text embedding in pgvector.

### 3. Semantic Search

**POST** `/api/embeddings/search`

Request:

```json
{
  "text": "How can I implement RAG in Java?"
}
```

Purpose: Retrieve semantically similar documents.

### 4. Upload Document (Versioned)

**POST** `/api/documents/upload`

Content-Type: `multipart/form-data`

Parameter:

| Parameter | Type | Required |
|---|---|---|
| file | File | Yes |
| documentKey | String | No (defaults to sanitized filename) |

Purpose: Extract document content, split it into chunks, redact PII, and store embeddings in pgvector with automatic versioning. Re-uploading identical content (same SHA-256 hash) skips re-embedding. Uploading updated content increments `version` and keeps previous versions inactive (`is_active = false`) for historical querying and rollback.

### 4a. Document Version Management & Async Ingestion (Kafka)

- **POST** `/api/documents/upload/async` (`EDITOR`/`ADMIN`) — Enqueue document ingestion on Kafka topic `rag.document.ingestion` (`202 Accepted` with `jobId`), with automatic retries and dead-letter topic (`rag.document.ingestion.dlt`).
- **GET** `/api/documents/jobs?limit=50` — List recent ingestion jobs for the current tenant.
- **GET** `/api/documents/jobs/{jobId}` — Check async job status (`PENDING`, `PROCESSING`, `COMPLETED`, `DEAD_LETTER`).
- **GET** `/api/documents` — List active documents for the current tenant.
- **GET** `/api/documents/{documentKey}/versions` — List all versions (active and inactive) for a document.
- **POST** `/api/documents/{documentKey}/rollback/{version}` — Deactivate the current version and reactivate an older version.
- **DELETE** `/api/documents/{documentKey}` — Soft-deactivate a document (keeps history for rollback). Pass `?purge=true` to permanently delete chunks and version history.

### Scalability & Advanced Retrieval Stack (Redis, Kafka, Hybrid Search, Reranking)

- **Hybrid Search + RRF:** Combines dense pgvector cosine similarity with PostgreSQL full-text search (`websearch_to_tsquery` + GIN index from `init/05-hybrid-search.sql`) via weighted Reciprocal Rank Fusion (`APP_RETRIEVAL_HYBRID_ENABLED=true`, `APP_RETRIEVAL_CANDIDATE_TOP_K=20`, `APP_RETRIEVAL_RRF_K=60`).
- **Custom Metadata Filters:** Upload documents with optional `metadata` JSON (sanitized, reserved keys blocked) and filter queries via optional `filters` map on `POST /api/rag/ask`, `/ask/stream`, and `/api/embeddings/search`.
- **Reranking:** Over-fetched candidates are reranked via `RerankerService` (`APP_RETRIEVAL_RERANKER_MODE=lexical|none`, combining fused RRF score, query-term coverage, and exact-phrase boost).
- **Redis** (`APP_REDIS_ENABLED=true`, `REDIS_HOST`, `REDIS_PORT`): Distributed rate limiting across app instances and tenant/version/filter-scoped RAG answer caching with O(1) epoch invalidation on upload/rollback/delete (graceful in-memory fallback if Redis is unreachable).
- **Kafka** (`APP_KAFKA_ENABLED=true`, `KAFKA_BOOTSTRAP_SERVERS`): Async ingestion pipeline with retries (`APP_KAFKA_MAX_RETRIES=3`) and DLT (`rag.document.ingestion.dlt`), tracked in PostgreSQL `ingestion_jobs` (`init/04-ingestion-jobs.sql`).
- **Circuit Breaker:** Fails fast with `503 Service Unavailable` after `APP_CIRCUIT_BREAKER_THRESHOLD` (default `5`) consecutive AI failures and auto-probes after `APP_CIRCUIT_BREAKER_OPEN_SECONDS` (default `30s`).
- **HikariCP Pool Tuning:** Configured via `DB_POOL_MAX_SIZE` (default `10`) and `DB_POOL_MIN_IDLE` (default `2`).

### 5. Chunk Preview

**POST** `/api/documents/chunk-preview?chunkSize=500`

Content-Type: `multipart/form-data`

Parameter:

| Parameter | Type |
|---|---|
| file | File |

Purpose: Experiment with document chunk sizes without storing the preview chunks.

### 6. Ask RAG Question

**POST** `/api/rag/ask`

Request:

```json
{
  "question": "What is the annual leave policy?",
  "documentKey": "hr-policy.pdf",
  "version": 1
}
```

(`documentKey` and `version` are optional. When omitted, only active/latest versions are searched. Pass both to query a specific historical/inactive version.)

Response:

```json
{
  "question": "What is the annual leave policy?",
  "answer": "Employees receive 20 days of annual leave per year [1].",
  "citations": [
    {
      "sourceNumber": 1,
      "documentId": "doc-id",
      "documentKey": "hr-policy.pdf",
      "version": 1,
      "filename": "hr-policy.pdf",
      "chunkIndex": 0,
      "score": 0.89,
      "excerpt": "Employees receive 20 days of annual leave per year..."
    }
  ],
  "grounded": true,
  "promptVersion": "v1",
  "usage": {
    "promptTokens": 120,
    "completionTokens": 18,
    "totalTokens": 138,
    "model": "gpt-4o-mini"
  }
}
```

Purpose: Retrieve relevant document chunks and generate a grounded answer with inline source citations, prompt version, and token usage metadata using OpenAI ChatClient.

### 7. Stream RAG Answer (SSE)

**POST** `/api/rag/ask/stream`

Accepts the same JSON body as `/api/rag/ask` and responds with `text/event-stream`:
- `event: token` — streamed answer text chunks (with rolling PII redaction when enabled)
- `event: metadata` — final JSON event containing `question`, `citations`, `grounded`, `promptVersion`, and `done: true`
- `event: error` — emitted on generation or output-guardrail failure

Prompt templates are externalized under `src/main/resources/prompts/` (`rag-system-v1.st`, `rag-user-v1.st`) and configured via `APP_PROMPT_VERSION`, `APP_PROMPT_MAX_CONTEXT_CHARS`, `APP_PROMPT_TEMPERATURE`, and `APP_PROMPT_MAX_TOKENS`.

## Guardrails and Security

All `/api/**` endpoints include:
- **JWT Authentication (HS256):** Pass `Authorization: Bearer <jwt>` verified against `APP_JWT_SECRET` (32+ bytes), validating `alg=HS256`, signature, `exp`, optional `nbf`/`iss`/`aud`, `sub`, `tenant_id`, and `roles`.
- **RBAC Authorization:** Roles `VIEWER`, `EDITOR`, and `ADMIN`:
  - `VIEWER`, `EDITOR`, `ADMIN`: `POST /api/rag/ask`, `POST /api/rag/ask/stream`, `GET /api/documents`, `GET /api/documents/{key}/versions`
  - `EDITOR`, `ADMIN`: `POST /api/documents/upload`, `POST /api/documents/{key}/rollback/{version}`, `POST /api/embeddings/*`
  - `ADMIN`: `DELETE /api/documents/{key}`, `GET /api/audit-logs`
- **API Key Fallback (Service-to-Service):** Pass `X-API-Key: <key>` matching `APP_API_KEYS` (comma-separated). Optional `app.security.api-key-tenants` pins a key to a specific tenant. Fails closed with `401` when neither JWT nor API keys are configured.
- **Hardened Tenant Isolation:** For JWTs and tenant-bound API keys, `tenant_id` is derived strictly from the authenticated identity; mismatched `X-Tenant-Id` headers are rejected with `403 Forbidden`. Optional PostgreSQL RLS policies are provided in `init/03-audit-and-rls.sql`.
- **Persistent Audit Trail:** All `/api/**` requests (including auth failures, tenant spoofing attempts, RBAC denials, rate-limit hits, and guardrail blocks) are recorded in `audit_log` (without raw secrets/tokens) and viewable by `ADMIN` via `GET /api/audit-logs?limit=50`.
- **Rate Limiting:** Sliding-window per-principal limit (`APP_RATE_LIMIT_RPM`, default `60` req/min) returning `429 Too Many Requests` with `Retry-After`.
- **Security Headers:** `X-Content-Type-Options`, `X-Frame-Options`, `Referrer-Policy`, `Cache-Control`, `Content-Security-Policy`, and `Strict-Transport-Security` (over HTTPS).
- **Input & Upload Validation:** `@NotBlank` + `@Size` caps on text DTOs, sanitized filenames, and Apache Tika magic-byte MIME verification against the extension allowlist.
- **AI Guardrails:**
  - Prompt-injection pattern detection and configurable blocked terms (`APP_BLOCKED_TERMS`) with Spring AI `SafeGuardAdvisor`.
  - Optional OpenAI moderation check (`APP_MODERATION_ENABLED=true`).
  - Automatic PII redaction (emails, SSNs, Luhn-checked card numbers, phone numbers) on inputs, stored chunks, and outputs (`APP_PII_REDACTION_ENABLED=true`).
  - Delimiter-isolated prompt context (`<context_source>`) with escaped closing tags.
  - Configurable `topK` (`APP_RAG_TOP_K`, default `5`) and `similarityThreshold` (`APP_RAG_SIMILARITY_THRESHOLD`, default `0.5`).
  - Citation bounds checks and lightweight lexical groundedness flag (`grounded`).
- **Centralized Error Handling:** `@RestControllerAdvice` returns structured JSON errors without stack traces.

## RAG Workflow

The application follows these two main workflows.

**Document ingestion:**

1. User uploads a document.
2. Apache Tika extracts document content.
3. TokenTextSplitter splits the content into chunks.
4. OpenAI generates embeddings.
5. Spring AI VectorStore stores the embeddings in pgvector.

**Question answering:**

1. User submits a question.
2. Spring AI generates a query embedding.
3. pgvector performs similarity search.
4. Relevant document chunks are retrieved.
5. Retrieved context is injected into the ChatClient prompt.
6. OpenAI generates the final response.

## Learning Objectives

This POC explores:

- Retrieval-Augmented Generation fundamentals.
- Embedding models and vector representations.
- Semantic search versus keyword search.
- Document extraction using Apache Tika.
- Token-based document chunking.
- Vector database integration using pgvector.
- Spring AI VectorStore abstraction.
- Spring AI ChatClient integration.
- Context-based LLM response generation.

## Current Scope and Limitations

This is an educational POC, not a production-ready application.

The current implementation focuses on:
- Document ingestion.
- Embedding generation.
- Vector storage.
- Semantic retrieval.
- Context-based answer generation.

Advanced features such as user accounts/JWT OAuth, conversation memory, retrieval evaluation, malware scanning, TLS termination, and distributed processing are outside the current scope.

## Author

Developed as a hands-on learning project to explore Java-based AI application development using Spring AI and Retrieval-Augmented Generation (RAG).