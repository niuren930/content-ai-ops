package com.contentaiops.platform.domain.asset;

/** 资产生命周期状态不允许执行目标动作。 */
public class AssetStateException extends RuntimeException {
    public AssetStateException(String message) {
        super(message);
    }
}
