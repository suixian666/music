package com.nuc.music.common.util;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;

/**
 * 对象拷贝工具类。
 *
 * <p>提供浅拷贝（字段值直接复制）与深拷贝（JSON 序列化往返），
 * 所有方法均为静态无状态实现。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
public final class BeanCopyUtils {

    private BeanCopyUtils() {
    }

    /**
     * 浅拷贝：创建目标类型实例并复制同名字段。
     *
     * @param source     源对象，可为 null
     * @param targetType 目标类型
     * @param <T>        目标类型
     * @return 目标对象，源为 null 时返回 null
     */
    public static <T> T shallowCopy(Object source, Class<T> targetType) {
        if (source == null) {
            return null;
        }
        try {
            T target = targetType.getDeclaredConstructor().newInstance();
            copyProperties(source, target);
            return target;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("浅拷贝失败：" + targetType.getName(), ex);
        }
    }

    /**
     * 将源对象的同名字段复制到目标对象。
     *
     * @param source 源对象
     * @param target 目标对象
     */
    public static void copyProperties(Object source, Object target) {
        if (source == null || target == null) {
            return;
        }
        Map<String, Field> sourceFields = collectFields(source.getClass());
        Map<String, Field> targetFields = collectFields(target.getClass());
        sourceFields.forEach((name, sourceField) -> {
            Field targetField = targetFields.get(name);
            if (targetField == null) {
                return;
            }
            if (!targetField.getType().isAssignableFrom(sourceField.getType())) {
                return;
            }
            try {
                sourceField.setAccessible(true);
                targetField.setAccessible(true);
                targetField.set(target, sourceField.get(source));
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("字段复制失败：" + name, ex);
            }
        });
    }

    /**
     * 深拷贝：通过 JSON 序列化往返实现。
     *
     * @param source     源对象
     * @param targetType 目标类型
     * @param <T>        目标类型
     * @return 目标对象
     */
    public static <T> T deepCopy(Object source, Class<T> targetType) {
        if (source == null) {
            return null;
        }
        return JsonUtils.fromJson(JsonUtils.toJson(source), targetType);
    }

    private static Map<String, Field> collectFields(Class<?> type) {
        Map<String, Field> fields = new HashMap<>();
        Class<?> current = type;
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())) {
                    continue;
                }
                fields.putIfAbsent(field.getName(), field);
            }
            current = current.getSuperclass();
        }
        return fields;
    }
}
