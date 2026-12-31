package com.contentaiops.platform.application.port.out.file;

import java.io.IOException;
import java.io.InputStream;

/** 预览派生内容仅用于本次响应，不产生可绕过授权的静态文件。 */
public interface PreviewRenderer {
    /** 将受支持的单帧图片等比缩小并去除原始元数据。 */
    byte[] thumbnail(InputStream input) throws IOException;
    /** 从受支持的办公文件中提取有上限的纯文本摘录。 */
    byte[] excerpt(InputStream input, String mime) throws IOException;
}
