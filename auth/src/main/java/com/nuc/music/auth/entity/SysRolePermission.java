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
 * 角色权限关联实体，对应 {@code sys_role_permission}。
 */
@Data
@TableName("sys_role_permission")
public class SysRolePermission implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 关联ID。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 角色ID。 */
    private Long roleId;

    /** 权限ID。 */
    private Long permissionId;

    /** 状态：1有效，0回收/停用。 */
    private Integer active;

    /** 乐观锁版本。 */
    @Version
    private Integer version;

    /** 创建时间。 */
    private LocalDateTime createdAt;

    /** 更新时间。 */
    private LocalDateTime updatedAt;
}
