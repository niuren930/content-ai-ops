package com.contentaiops.platform.domain.asset;

/** 资产生命周期状态不允许执行目标动作。 */
public class AssetStateException extends RuntimeException {
    /** 使用中文领域提示创建状态流转异常。 */
    public AssetStateException(String message) {
        super(message);
    }
}
