package com.nuc.music.common.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 集合工具类。
 *
 * <p>所有方法均为静态无状态实现，null 安全。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
public final class CollectionUtils {

    private CollectionUtils() {
    }

    /**
     * 判断集合是否为空。
     *
     * @param collection 集合
     * @return true 表示空
     */
    public static boolean isEmpty(Collection<?> collection) {
        return collection == null || collection.isEmpty();
    }

    /**
     * 判断集合是否非空。
     *
     * @param collection 集合
     * @return true 表示非空
     */
    public static boolean isNotEmpty(Collection<?> collection) {
        return !isEmpty(collection);
    }

    /**
     * 判断 Map 是否为空。
     *
     * @param map Map
     * @return true 表示空
     */
    public static boolean isEmpty(Map<?, ?> map) {
        return map == null || map.isEmpty();
    }

    /**
     * null 转为空集合。
     *
     * @param collection 集合
     * @param <T>        元素类型
     * @return 非 null 集合
     */
    public static <T> Collection<T> nullSafe(Collection<T> collection) {
        return collection == null ? Collections.emptyList() : collection;
    }

    /**
     * 取第一个元素。
     *
     * @param collection 集合
     * @param <T>        元素类型
     * @return Optional
     */
    public static <T> Optional<T> first(Collection<T> collection) {
        if (isEmpty(collection)) {
            return Optional.empty();
        }
        return Optional.ofNullable(collection.iterator().next());
    }

    /**
     * 取最后一个元素。
     *
     * @param list 列表
     * @param <T>  元素类型
     * @return Optional
     */
    public static <T> Optional<T> last(List<T> list) {
        if (isEmpty(list)) {
            return Optional.empty();
        }
        return Optional.ofNullable(list.get(list.size() - 1));
    }

    /**
     * 按指定大小切分列表。
     *
     * @param list 列表
     * @param size 每段大小
     * @param <T>  元素类型
     * @return 分段列表
     */
    public static <T> List<List<T>> partition(List<T> list, int size) {
        if (isEmpty(list) || size <= 0) {
            return Collections.emptyList();
        }
        List<List<T>> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i += size) {
            result.add(new ArrayList<>(list.subList(i, Math.min(i + size, list.size()))));
        }
        return result;
    }

    /**
     * 按 key 分组，保持插入顺序。
     *
     * @param collection 集合
     * @param classifier 分组函数
     * @param <T>        元素类型
     * @param <K>        key 类型
     * @return 分组结果
     */
    public static <T, K> Map<K, List<T>> groupBy(Collection<T> collection, Function<T, K> classifier) {
        if (isEmpty(collection)) {
            return Collections.emptyMap();
        }
        return collection.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(classifier, LinkedHashMap::new, Collectors.toList()));
    }

    /**
     * 按字段去重，保持插入顺序。
     *
     * @param collection 集合
     * @param keyMapper  去重 key 函数
     * @param <T>        元素类型
     * @param <K>        key 类型
     * @return 去重后的列表
     */
    public static <T, K> List<T> distinctBy(Collection<T> collection, Function<T, K> keyMapper) {
        if (isEmpty(collection)) {
            return Collections.emptyList();
        }
        Set<K> seen = new LinkedHashSet<>();
        List<T> result = new ArrayList<>();
        for (T item : collection) {
            if (item == null) {
                continue;
            }
            if (seen.add(keyMapper.apply(item))) {
                result.add(item);
            }
        }
        return result;
    }

    /**
     * 拼接集合元素。
     *
     * @param collection 集合
     * @param delimiter  分隔符
     * @return 拼接结果
     */
    public static String join(Collection<?> collection, String delimiter) {
        return StringUtils.join(collection, delimiter);
    }

    /**
     * 映射集合。
     *
     * @param collection 集合
     * @param mapper     映射函数
     * @param <T>        原类型
     * @param <R>        目标类型
     * @return 映射结果
     */
    public static <T, R> List<R> map(Collection<T> collection, Function<T, R> mapper) {
        if (isEmpty(collection)) {
            return Collections.emptyList();
        }
        return collection.stream().filter(Objects::nonNull).map(mapper).collect(Collectors.toList());
    }

    /**
     * 过滤集合。
     *
     * @param collection 集合
     * @param predicate  断言
     * @param <T>        元素类型
     * @return 过滤结果
     */
    public static <T> List<T> filter(Collection<T> collection, Predicate<T> predicate) {
        if (isEmpty(collection)) {
            return Collections.emptyList();
        }
        return collection.stream().filter(Objects::nonNull).filter(predicate).collect(Collectors.toList());
    }
}
