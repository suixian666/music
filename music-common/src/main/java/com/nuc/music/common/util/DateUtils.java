package com.nuc.music.common.util;

import com.nuc.music.common.constant.CommonConstants;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 日期时间工具类。
 *
 * <p>所有方法均为静态无状态实现，统一使用 {@link CommonConstants#ZONE_ID} 时区。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
public final class DateUtils {

    private static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern(CommonConstants.DATE_TIME_PATTERN);

    private DateUtils() {
    }

    /**
     * 获取当前时间。
     *
     * @return 当前时间
     */
    public static LocalDateTime now() {
        return LocalDateTime.now(CommonConstants.ZONE_ID);
    }

    /**
     * 获取今天日期。
     *
     * @return 今天
     */
    public static LocalDate today() {
        return LocalDate.now(CommonConstants.ZONE_ID);
    }

    /**
     * 按默认格式格式化时间。
     *
     * @param dateTime 时间
     * @return 字符串
     */
    public static String format(LocalDateTime dateTime) {
        return dateTime == null ? null : DATE_TIME_FORMATTER.format(dateTime);
    }

    /**
     * 按指定格式格式化时间。
     *
     * @param dateTime 时间
     * @param pattern  格式
     * @return 字符串
     */
    public static String format(LocalDateTime dateTime, String pattern) {
        return dateTime == null ? null : DateTimeFormatter.ofPattern(pattern).format(dateTime);
    }

    /**
     * 按默认格式解析时间。
     *
     * @param text 字符串
     * @return 时间
     */
    public static LocalDateTime parse(String text) {
        return text == null ? null : LocalDateTime.parse(text, DATE_TIME_FORMATTER);
    }

    /**
     * 按指定格式解析时间。
     *
     * @param text    字符串
     * @param pattern 格式
     * @return 时间
     */
    public static LocalDateTime parse(String text, String pattern) {
        return text == null ? null : LocalDateTime.parse(text, DateTimeFormatter.ofPattern(pattern));
    }

    /**
     * 按日期格式解析日期。
     *
     * @param text 字符串
     * @return 日期
     */
    public static LocalDate parseDate(String text) {
        return text == null ? null : LocalDate.parse(text, DateTimeFormatter.ofPattern(CommonConstants.DATE_PATTERN));
    }

    /**
     * 按日期格式格式化日期。
     *
     * @param date 日期
     * @return 字符串
     */
    public static String formatDate(LocalDate date) {
        return date == null ? null : DateTimeFormatter.ofPattern(CommonConstants.DATE_PATTERN).format(date);
    }

    /**
     * 增加天数。
     *
     * @param dateTime 时间
     * @param days     天数，可为负
     * @return 新时间
     */
    public static LocalDateTime plusDays(LocalDateTime dateTime, long days) {
        return dateTime == null ? null : dateTime.plusDays(days);
    }

    /**
     * 增加小时。
     *
     * @param dateTime 时间
     * @param hours    小时数，可为负
     * @return 新时间
     */
    public static LocalDateTime plusHours(LocalDateTime dateTime, long hours) {
        return dateTime == null ? null : dateTime.plusHours(hours);
    }

    /**
     * 增加分钟。
     *
     * @param dateTime 时间
     * @param minutes  分钟数，可为负
     * @return 新时间
     */
    public static LocalDateTime plusMinutes(LocalDateTime dateTime, long minutes) {
        return dateTime == null ? null : dateTime.plusMinutes(minutes);
    }

    /**
     * 取当天开始时间。
     *
     * @param date 日期
     * @return 当天 00:00:00
     */
    public static LocalDateTime startOfDay(LocalDate date) {
        return date == null ? null : date.atStartOfDay();
    }

    /**
     * 取当天结束时间。
     *
     * @param date 日期
     * @return 当天 23:59:59
     */
    public static LocalDateTime endOfDay(LocalDate date) {
        return date == null ? null : date.atTime(23, 59, 59);
    }

    /**
     * 计算两个日期之间的天数。
     *
     * @param start 开始日期
     * @param end   结束日期
     * @return 天数，可为负
     */
    public static long daysBetween(LocalDate start, LocalDate end) {
        return Duration.between(start.atStartOfDay(), end.atStartOfDay()).toDays();
    }

    /**
     * 判断是否早于目标时间。
     *
     * @param source 源时间
     * @param target 目标时间
     * @return true 表示早于
     */
    public static boolean isBefore(LocalDateTime source, LocalDateTime target) {
        return source != null && target != null && source.isBefore(target);
    }

    /**
     * 判断是否晚于目标时间。
     *
     * @param source 源时间
     * @param target 目标时间
     * @return true 表示晚于
     */
    public static boolean isAfter(LocalDateTime source, LocalDateTime target) {
        return source != null && target != null && source.isAfter(target);
    }

    /**
     * 转毫秒时间戳。
     *
     * @param dateTime 时间
     * @return 毫秒
     */
    public static long toEpochMilli(LocalDateTime dateTime) {
        return dateTime == null ? 0L : dateTime.atZone(CommonConstants.ZONE_ID).toInstant().toEpochMilli();
    }

    /**
     * 毫秒时间戳转时间。
     *
     * @param epochMilli 毫秒
     * @return 时间
     */
    public static LocalDateTime fromEpochMilli(long epochMilli) {
        return LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(epochMilli), CommonConstants.ZONE_ID);
    }

    /**
     * 生成小时键（yyyyMMddHH）。
     *
     * @param dateTime 时间
     * @return 小时键
     */
    public static String hourKey(LocalDateTime dateTime) {
        return format(dateTime, CommonConstants.HOUR_KEY_PATTERN);
    }

    /**
     * 生成日键（yyyyMMdd）。
     *
     * @param dateTime 时间
     * @return 日键
     */
    public static String dayKey(LocalDateTime dateTime) {
        return format(dateTime, CommonConstants.DAY_KEY_PATTERN);
    }

    /**
     * 生成月键（yyyyMM）。
     *
     * @param dateTime 时间
     * @return 月键
     */
    public static String monthKey(LocalDateTime dateTime) {
        return format(dateTime, CommonConstants.MONTH_KEY_PATTERN);
    }
}
