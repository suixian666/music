package com.nuc.music.common.json;

import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.SerializationConfig;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.BeanPropertyWriter;
import com.fasterxml.jackson.databind.ser.BeanSerializerModifier;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.util.List;

/**
 * Long 型 ID 序列化为字符串。
 *
 * <p>雪花 ID 为 19 位，超出 JavaScript Number 安全整数范围（2^53-1），
 * 直接以数字返回会在前端丢失精度（例如 ...346690 变成 ...346700），
 * 导致按 ID 编辑/测试/删除时找不到记录。此处仅对「id / 以 Id 结尾」的
 * Long 字段输出字符串，分页 total、计数等数值字段保持数字类型。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
public class LongIdModule extends SimpleModule {

    private static final long serialVersionUID = 1L;

    public LongIdModule() {
        super("aigw-long-id-module");
        setSerializerModifier(new BeanSerializerModifier() {
            @Override
            public List<BeanPropertyWriter> changeProperties(SerializationConfig config,
                                                             BeanDescription beanDesc,
                                                             List<BeanPropertyWriter> writers) {
                for (BeanPropertyWriter writer : writers) {
                    Class<?> raw = writer.getType().getRawClass();
                    boolean isLong = raw == Long.class || raw == long.class;
                    if (isLong && isIdField(writer.getName())) {
                        writer.assignSerializer(ToStringSerializer.instance);
                    }
                }
                return writers;
            }
        });
    }

    private boolean isIdField(String name) {
        return "id".equals(name) || name.endsWith("Id");
    }
}
