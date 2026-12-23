package com.nuc.music.config;

import com.nuc.music.common.constant.CommonConstants;
import com.nuc.music.common.json.LongIdModule;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateDeserializer;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateTimeDeserializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateSerializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateTimeSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.format.DateTimeFormatter;
import java.util.TimeZone;

/**
 * Jackson 序列化配置。
 *
 * <p>统一时区、日期格式、空值输出策略与未知字段容错策略，
 * 避免不同环境序列化结果不一致。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
@Configuration
public class JacksonConfig {

    /**
     * 自定义 Jackson 构建器。
     *
     * @return 定制器
     */
    @Bean
    public Jackson2ObjectMapperBuilderCustomizer jacksonCustomizer() {
        DateTimeFormatter dateTimeFormatter = DateTimeFormatter.ofPattern(CommonConstants.DATE_TIME_PATTERN);
        DateTimeFormatter dateFormatter = DateTimeFormatter.ofPattern(CommonConstants.DATE_PATTERN);
        return builder -> builder
                .timeZone(TimeZone.getTimeZone(CommonConstants.ZONE_ID))
                .simpleDateFormat(CommonConstants.DATE_TIME_PATTERN)
                // 雪花 ID（19 位 Long）超出 JS 安全整数，统一按字符串输出，避免前端精度丢失
                .modulesToInstall(new LongIdModule())
                .serializationInclusion(JsonInclude.Include.ALWAYS)
                .serializers(new LocalDateTimeSerializer(dateTimeFormatter),
                        new LocalDateSerializer(dateFormatter))
                .deserializers(new LocalDateTimeDeserializer(dateTimeFormatter),
                        new LocalDateDeserializer(dateFormatter))
                .featuresToDisable(
                        DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                        SerializationFeature.WRITE_DATES_AS_TIMESTAMPS,
                        SerializationFeature.FAIL_ON_EMPTY_BEANS);
    }
}
