package com.nuc.music.auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 权限点表实体，对应 {@code sys_permission}。
 */
@Data
@TableName("sys_permission")
public class SysPermission implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 权限ID。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 权限标识。 */
    private String code;

    /** 权限名称（页面显示）。 */
    private String name;

    /** 所属模块。 */
    private String module;

    /** 权限说明。 */
    private String description;

    /** 状态：1启用，0停用。 */
    private Integer active;

    /** 乐观锁版本。 */
    @Version
    private Integer version;

    /** 创建时间。 */
    private LocalDateTime createdAt;

    /** 更新时间。 */
    private LocalDateTime updatedAt;
}
