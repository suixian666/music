package com.nuc.music.config;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/**
 * Mapper 扫描配置：只注册带有 @Mapper 注解的业务 Mapper 接口。
 */
@Configuration
@MapperScan(basePackages = "com.nuc.music", annotationClass = Mapper.class)
public class MybatisMapperConfig {
}
