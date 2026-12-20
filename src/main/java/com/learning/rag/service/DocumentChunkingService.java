package com.learning.rag.service;

import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TextSplitter;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

@Service
public class DocumentChunkingService {
    private final TextSplitter textSplitter;

    public DocumentChunkingService() {
        this.textSplitter = TokenTextSplitter.builder()
                .withChunkSize(500)
                .withMinChunkSizeChars(100)
                .withMinChunkLengthToEmbed(10)
                .withMaxNumChunks(10000)
                .withChunkOverlap(50)
                .withKeepSeparator(true)
                .build();
    }

    public List<Document> splitDocuments(
            List<Document> documents ) throws IOException
    {
        return textSplitter.apply(documents);
    }
}
