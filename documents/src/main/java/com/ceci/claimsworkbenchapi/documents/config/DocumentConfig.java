package com.ceci.claimsworkbenchapi.documents.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({DocumentStorageProperties.class, GcsCredentialsProperties.class})
public class DocumentConfig {
}
