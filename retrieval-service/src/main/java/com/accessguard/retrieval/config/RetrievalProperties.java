package com.accessguard.retrieval.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param topK how many chunks the k-NN retrieval returns as context. */
@ConfigurationProperties(prefix = "accessguard.retrieval")
public record RetrievalProperties(@DefaultValue("5") int topK) {
}
