package com.cantamony.aicoreintelligenceapi.config

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.net.URI

/**
 * S3 호환 스토리지(MinIO / AWS S3) 설정.
 * application.yml의 s3.* 값으로 전환 시 endpoint, region 등만 변경하면 됨.
 */
@Configuration
@EnableConfigurationProperties(S3Properties::class)
class S3Config {

    @Bean
    fun s3Client(s3Properties: S3Properties): S3Client {
        val props = s3Properties
        return S3Client.builder()
            .region(Region.of(props.region))
            .endpointOverride(URI.create(props.endpoint))
            .forcePathStyle(true) // MinIO path-style (bucket in path)
            .credentialsProvider(
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(props.accessKey, props.secretKey)
                )
            )
            .build()
    }

    @Bean
    fun s3Presigner(s3Properties: S3Properties): S3Presigner {
        val props = s3Properties
        val pathStyleConfig = S3Configuration.builder()
            .pathStyleAccessEnabled(true)
            .build()
        return S3Presigner.builder()
            .region(Region.of(props.region))
            .endpointOverride(URI.create(props.endpoint))
            .serviceConfiguration(pathStyleConfig)
            .credentialsProvider(
                StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(props.accessKey, props.secretKey)
                )
            )
            .build()
    }
}

@ConfigurationProperties(prefix = "s3")
data class S3Properties(
    var endpoint: String = "http://localhost:9000",
    var accessKey: String = "",
    var secretKey: String = "",
    var bucketName: String = "",
    var region: String = "us-east-1",
    var presignedExpirationMinutes: Long = 60L
)
