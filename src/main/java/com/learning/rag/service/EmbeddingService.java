package com.learning.rag.service;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class EmbeddingService {
    private final EmbeddingModel embeddingModel;
    private final VectorStore vectorStore;

    public EmbeddingService(EmbeddingModel embeddingModel, VectorStore vectorStore) {
        this.embeddingModel = embeddingModel;
        this.vectorStore = vectorStore;
    }

    public int generateEmbeddingVector(String string) {
        float[] vector = embeddingModel.embed(string);
        return vector.length;
    }

    public void storeText(String string){
        Document document = new Document(string);
        vectorStore.add(List.of(document));
    }

    public List<Document> searchSimilarText(String query){
        return vectorStore.similaritySearch(query);

    }
}
