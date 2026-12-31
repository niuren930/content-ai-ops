package com.contentaiops.platform.application.port.out.asset;

import java.util.UUID;

/**
 * 资产目录的筛选和排序，不包含由授权服务决定的空间与操作人。
 *
 * @param title 标题中包含的文本，去掉首尾空白后为空表示不限
 * @param publication 发布状态，空值表示不限
 * @param sort 排序方式，默认按创建时间倒序
 * @param personal 个人目录条件，空值表示不按个人整理状态过滤
 */
public record AssetListFilter(String title, Publication publication, Sort sort, Personal personal) {
    /** 兼容其他业务中的普通资产选择器。 */
    public AssetListFilter(String title, Publication publication, Sort sort) {
        this(title, publication, sort, null);
    }

    /**
     * 文件夹归属与受限读取主体分别传递，空间读取者也只能使用自己的目录。
     * @param ownerId 来自当前会话的账号标识
     * @param folderId 指定文件夹，空值时不指定
     * @param unfiled 仅未归类
     * @param mine 仅本人创建
     */
    public record Personal(UUID ownerId, UUID folderId, boolean unfiled, boolean mine) {}

    /** 统一处理未提供的可选条件。 */
    public AssetListFilter {
        title = title == null ? "" : title.strip();
        sort = sort == null ? Sort.NEWEST : sort;
    }

    /** 先判断资产是否撤回，再判断有无当前正式版。 */
    public enum Publication {
        /** 未撤回且尚无正式版。 */
        PENDING,
        /** 未撤回且有正式版。 */
        PUBLISHED,
        /** 已撤回的资产。 */
        WITHDRAWN
    }

    /** 同一排序值用资产标识打破平局。 */
    public enum Sort {
        /** 最新创建在前。 */
        NEWEST,
        /** 最早创建在前。 */
        OLDEST,
        /** 按数据库排序规则对标题升序排列。 */
        TITLE
    }
}
