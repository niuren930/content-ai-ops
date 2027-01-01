package com.contentaiops.platform.application.port.out.file;

import com.contentaiops.platform.domain.file.DocumentText;
import java.io.IOException;

/** 本地只读解析，不发送至外部服务，不执行公式、脚本或附件。 */
public interface DocumentExtractor {
    /** 原件已通过安全扫描并校验大小和摘要。 */
    DocumentText extract(byte[] source, String mime) throws IOException;
}
