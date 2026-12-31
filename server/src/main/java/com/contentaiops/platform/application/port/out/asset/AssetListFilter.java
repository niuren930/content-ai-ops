package com.contentaiops.platform.application.port.out.asset;

import java.util.UUID;

/**
 * 资产目录的筛选和排序，不包含由授权服务决定的空间与操作人。
 *
 * @param title 标题中包含的文本，去掉首尾空白后为空表示不限
 * @param publication 发布状态，空值表示不限
 * @param sort 排序方式，默认按创建时间倒序
 * @param library 团队目录、检索和个人快捷入口条件
 * @param personal 个人目录条件，空值表示不按个人整理状态过滤
 */
public record AssetListFilter(String title, Publication publication, Sort sort, Personal personal, Library library) {
    /** 原个人文件夹查询继续使用原过滤语义。 */
    public AssetListFilter(String title, Publication publication, Sort sort, Personal personal) {
        this(title, publication, sort, personal, null);
    }

    /** 个人快捷入口。 */
    public enum View {
        /** 收藏内容。 */
        FAVORITES,
        /** 按最近一次访问倒序。 */
        RECENT
    }

    /**
     * 扩展筛选的文件可见范围只能由应用层推导。
     * @param teamFolderId 团队目录含其直接子目录
     * @param keyword 跨字段字面检索
     * @param label 精确团队标签
     * @param extension 文件扩展名
     * @param view 当前账号快捷视图
     * @param files 允许检索文件元数据
     * @param restrictedFiles 只匹配本人可见的文件
     */
    public record Library(
            UUID teamFolderId,
            String keyword,
            String label,
            String extension,
            View view,
            boolean files,
            boolean restrictedFiles) {
        /** 最近访问优先按访问时间排序。 */
        public boolean isRecent() {
            return view == View.RECENT;
        }
    }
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
