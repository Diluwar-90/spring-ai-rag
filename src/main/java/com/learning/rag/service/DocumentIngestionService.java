package com.learning.rag.service;

import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.tags.form.SelectTag;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class DocumentIngestionService {
    private final VectorStore vectorStore;
    private final DocumentChunkingService chunkingService;

    public DocumentIngestionService(VectorStore vectorStore, DocumentChunkingService  chunkingService) {
        this.vectorStore = vectorStore;
        this.chunkingService = chunkingService;
    }

    private static final Set<String> ALLOWED_EXTENSIONS =
            Set.of("pdf", "docx", "doc", "txt", "pptx", "ppt");

    public int uploadDocument(MultipartFile file) throws IOException {
        if(file.isEmpty()){
            throw new IllegalArgumentException("File is empty");
        }

        String fileName = file.getOriginalFilename();

        if (fileName == null || !fileName.contains(".")) {
            throw new IllegalArgumentException("Invalid file name");
        }

        String extension = fileName.substring(fileName.lastIndexOf(".")+1).toLowerCase(Locale.ROOT);

        if(!ALLOWED_EXTENSIONS.contains(extension)){
            throw new IllegalArgumentException("Invalid file extension");
        }

        byte[] fileBytes= file.getBytes();

        ByteArrayResource  resource = new ByteArrayResource(fileBytes){
            @Override
            public String getFilename() {
                return fileName;
            }
        };

        TikaDocumentReader reader = new TikaDocumentReader(resource);

        List<Document> documents = reader.read();

        if(documents.isEmpty()){
            throw new IllegalArgumentException("No documents found");
        }

        documents.forEach(document -> {
            document.getMetadata().put("filename", fileName);

        });

        List<Document> chunks = chunkingService.splitDocuments(documents);

        for (int i = 0; i < chunks.size(); i++) {
            chunks.get(i).getMetadata().put("chunk_index", i);
        }

        vectorStore.add(chunks);

        return documents.size();

    }

}
