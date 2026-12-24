package com.synccloud.filesync.media;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 媒体对象存储配置（silo / S3 协议）。凭证只走环境变量或密文配置，不明文下发前端。
 */
@Data
@Component
@ConfigurationProperties(prefix = "media.s3")
public class MediaStorageProperties {
    /** 关闭后不影响采集入库：图片按 base64 存量口径处理。 */
    private boolean enabled = false;
    private String endpoint = "http://localhost:9000";
    private String region = "us-east-1";
    private String bucket = "fss-media";
    /** 对象 key 前缀，默认 media。 */
    private String prefix = "media";
    private String accessKey;
    private String secretKey;
    /** silo / MinIO 需要 path-style 访问。 */
    private boolean pathStyle = true;
    private boolean autoCreateBucket = true;
}
