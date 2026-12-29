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

### 4. Upload Document

**POST** `/api/documents/upload`

Content-Type: `multipart/form-data`

Parameter:

| Parameter | Type |
|---|---|
| file | File |

Purpose: Extract document content, split it into chunks and store embeddings in pgvector.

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
  "question": "What is the annual leave policy?"
}
```

Response:

```json
{
  "question": "What is the annual leave policy?",
  "answer": "Employees receive 20 days of annual leave per year [1].",
  "citations": [
    {
      "sourceNumber": 1,
      "documentId": "doc-id",
      "filename": "hr-policy.pdf",
      "chunkIndex": 0,
      "score": 0.89,
      "excerpt": "Employees receive 20 days of annual leave per year..."
    }
  ]
}
```

Purpose: Retrieve relevant document chunks and generate a grounded answer with inline source citations using OpenAI ChatClient.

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

Advanced features such as authentication, conversation memory, retrieval evaluation, production security and distributed processing are outside the current scope.

## Author

Developed as a hands-on learning project to explore Java-based AI application development using Spring AI and Retrieval-Augmented Generation (RAG).