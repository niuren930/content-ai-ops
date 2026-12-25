package com.contentaiops.platform.domain.file;

/** 文件元数据或内容未满足领域约束。 */
public class InvalidFileException extends RuntimeException {
    /** 使用中文提示创建文件校验异常。 */
    public InvalidFileException(String message) {
        super(message);
    }
}
