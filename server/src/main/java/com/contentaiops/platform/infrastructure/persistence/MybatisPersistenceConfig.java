package com.contentaiops.platform.infrastructure.persistence;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/** 统一注册 MyBatis-Plus 持久化 Mapper。 */
@Configuration
@MapperScan("com.contentaiops.platform.infrastructure.persistence.mapper")
public class MybatisPersistenceConfig {
}
