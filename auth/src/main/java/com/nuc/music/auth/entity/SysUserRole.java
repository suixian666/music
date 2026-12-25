package com.nuc.music.auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 用户角色关联实体，对应 {@code sys_user_role}。
 */
@Data
@TableName("sys_user_role")
public class SysUserRole implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 关联ID。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 用户ID。 */
    private Long userId;

    /** 角色ID。 */
    private Long roleId;

    /** 创建时间。 */
    private LocalDateTime createdAt;
}
