package com.contentaiops.platform.application.port.out.file;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/** 文件内容存储端口，屏蔽本地磁盘与对象存储的差异。 */
public interface FileStorage {
    /** 判断原件存储整体能否读取，避免卷失联时领取任务，单个对象仍须在打开时核验。 */
    boolean readable();

    /** 将临时文件内容写入指定对象键。 */
    void put(String objectKey, Path source) throws IOException;

    /** 判断对象键对应的内容是否存在。 */
    boolean exists(String objectKey) throws IOException;

    /** 打开对象键对应的内容流。 */
    InputStream open(String objectKey) throws IOException;

    /** 删除对象键对应的内容；不存在时应保持幂等。 */
    void delete(String objectKey) throws IOException;
}
