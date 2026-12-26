package com.contentaiops.platform.infrastructure.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.UserAccountEntity;
import org.apache.ibatis.annotations.Mapper;

/** 用户账户 MyBatis-Plus 基础 Mapper，提供用户账户实体的通用增删改查。 */
@Mapper
public interface UserAccountMapper extends BaseMapper<UserAccountEntity> {}
