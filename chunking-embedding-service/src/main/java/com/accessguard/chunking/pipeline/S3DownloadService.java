package com.accessguard.chunking.pipeline;

import com.accessguard.chunking.config.S3Properties;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

@Service
public class S3DownloadService {

    private final S3Client s3Client;
    private final S3Properties properties;

    public S3DownloadService(S3Client s3Client, S3Properties properties) {
        this.s3Client = s3Client;
        this.properties = properties;
    }

    public byte[] download(String key) {
        try {
            return s3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(properties.bucket())
                    .key(key)
                    .build()).asByteArray();
        } catch (SdkException e) {
            throw new TextExtractionException(
                    "Failed to download %s from bucket %s: %s".formatted(key, properties.bucket(), e.getMessage()), e);
        }
    }
}
