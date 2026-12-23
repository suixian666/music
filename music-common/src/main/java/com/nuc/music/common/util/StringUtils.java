package com.nuc.music.common.util;

import java.util.Collection;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 字符串工具类。
 *
 * <p>所有方法均为静态无状态实现，null 安全。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
public final class StringUtils {

    private StringUtils() {
    }

    /**
     * 判断字符串是否为 null 或空白。
     *
     * @param text 字符串
     * @return true 表示空白
     */
    public static boolean isBlank(String text) {
        return text == null || text.trim().isEmpty();
    }

    /**
     * 判断字符串是否非空白。
     *
     * @param text 字符串
     * @return true 表示非空白
     */
    public static boolean isNotBlank(String text) {
        return !isBlank(text);
    }

    /**
     * 判断字符串是否为 null 或空串。
     *
     * @param text 字符串
     * @return true 表示空
     */
    public static boolean isEmpty(String text) {
        return text == null || text.isEmpty();
    }

    /**
     * 判断字符串是否非空。
     *
     * @param text 字符串
     * @return true 表示非空
     */
    public static boolean isNotEmpty(String text) {
        return !isEmpty(text);
    }

    /**
     * 空白时返回默认值。
     *
     * @param text         字符串
     * @param defaultValue 默认值
     * @return 结果
     */
    public static String defaultIfBlank(String text, String defaultValue) {
        return isBlank(text) ? defaultValue : text;
    }

    /**
     * 空串时返回默认值。
     *
     * @param text         字符串
     * @param defaultValue 默认值
     * @return 结果
     */
    public static String defaultIfEmpty(String text, String defaultValue) {
        return isEmpty(text) ? defaultValue : text;
    }

    /**
     * 去除首尾空白，null 返回空串。
     *
     * @param text 字符串
     * @return 结果
     */
    public static String trimToEmpty(String text) {
        return text == null ? "" : text.trim();
    }

    /**
     * 使用分隔符拼接集合。
     *
     * @param items     集合
     * @param delimiter 分隔符
     * @return 拼接结果
     */
    public static String join(Collection<?> items, String delimiter) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        return items.stream().map(String::valueOf).collect(Collectors.joining(delimiter));
    }

    /**
     * 按分隔符切分。
     *
     * @param text      字符串
     * @param delimiter 分隔符
     * @return 数组，空输入返回空数组
     */
    public static String[] split(String text, String delimiter) {
        if (isEmpty(text)) {
            return new String[0];
        }
        return text.split(java.util.regex.Pattern.quote(delimiter));
    }

    /**
     * 驼峰转下划线。
     *
     * @param text 驼峰字符串
     * @return 下划线字符串
     */
    public static String camelToUnderline(String text) {
        if (isEmpty(text)) {
            return text;
        }
        StringBuilder builder = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) {
                    builder.append('_');
                }
                builder.append(Character.toLowerCase(c));
            } else {
                builder.append(c);
            }
        }
        return builder.toString();
    }

    /**
     * 下划线转驼峰。
     *
     * @param text 下划线字符串
     * @return 驼峰字符串
     */
    public static String underlineToCamel(String text) {
        if (isEmpty(text)) {
            return text;
        }
        StringBuilder builder = new StringBuilder(text.length());
        boolean upperNext = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '_') {
                upperNext = true;
            } else if (upperNext) {
                builder.append(Character.toUpperCase(c));
                upperNext = false;
            } else {
                builder.append(Character.toLowerCase(c));
            }
        }
        return builder.toString();
    }

    /**
     * 生成 32 位无横线 UUID。
     *
     * @return UUID
     */
    public static String uuid() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 脱敏：保留首尾若干字符。
     *
     * @param text  原文
     * @param left  保留左侧长度
     * @param right 保留右侧长度
     * @return 脱敏结果
     */
    public static String mask(String text, int left, int right) {
        if (isEmpty(text) || left < 0 || right < 0 || text.length() <= left + right) {
            return text;
        }
        StringBuilder builder = new StringBuilder();
        builder.append(text, 0, left);
        builder.append("*".repeat(text.length() - left - right));
        builder.append(text.substring(text.length() - right));
        return builder.toString();
    }

    /**
     * 手机号脱敏。
     *
     * @param mobile 手机号
     * @return 脱敏结果
     */
    public static String maskMobile(String mobile) {
        return mask(mobile, 3, 4);
    }

    /**
     * Token/密钥脱敏。
     *
     * @param token 令牌
     * @return 脱敏结果
     */
    public static String maskToken(String token) {
        return mask(token, 4, 4);
    }

    /**
     * 取左侧字符。
     *
     * @param text   字符串
     * @param length 长度
     * @return 结果
     */
    public static String left(String text, int length) {
        if (isEmpty(text) || length <= 0) {
            return "";
        }
        return text.length() <= length ? text : text.substring(0, length);
    }

    /**
     * 取右侧字符。
     *
     * @param text   字符串
     * @param length 长度
     * @return 结果
     */
    public static String right(String text, int length) {
        if (isEmpty(text) || length <= 0) {
            return "";
        }
        return text.length() <= length ? text : text.substring(text.length() - length);
    }

    /**
     * 忽略大小写判断包含。
     *
     * @param text  源字符串
     * @param piece 片段
     * @return true 表示包含
     */
    public static boolean containsIgnoreCase(String text, String piece) {
        if (text == null || piece == null) {
            return false;
        }
        return text.toLowerCase(Locale.ROOT).contains(piece.toLowerCase(Locale.ROOT));
    }

    /**
     * 首字母大写。
     *
     * @param text 字符串
     * @return 结果
     */
    public static String capitalize(String text) {
        if (isEmpty(text)) {
            return text;
        }
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /**
     * 首字母小写。
     *
     * @param text 字符串
     * @return 结果
     */
    public static String uncapitalize(String text) {
        if (isEmpty(text)) {
            return text;
        }
        return Character.toLowerCase(text.charAt(0)) + text.substring(1);
    }
}
