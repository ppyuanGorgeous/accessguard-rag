package com.accessguard.permissionsync.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "accessguard.opensearch")
public record OpenSearchProperties(
        String endpoint,
        @DefaultValue("document-chunks") String index,
        @DefaultValue("NONE") AuthMode authMode,
        String awsRegion,
        @DefaultValue("aoss") String awsService) {

    /**
     * NONE: local self-managed OpenSearch (docker-compose), unauthenticated -
     * the default, so no profile/property change means no behavior change.
     * AWS_SIGV4: OpenSearch Serverless ("aoss") or the managed OpenSearch
     * Service ("es") - every request is signed with the caller's AWS
     * credentials; see the "serverless" Spring profile.
     */
    public enum AuthMode { NONE, AWS_SIGV4 }
}
