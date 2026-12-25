package com.nuc.music.auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 用户表实体，对应 {@code sys_user}。
 */
@Data
@TableName("sys_user")
public class SysUser implements Serializable{

    @Serial
    private static final long serialVersionUID = 1L;

    /** 用户ID。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 登录名。 */
    private String username;

    /** BCrypt 哈希。 */
    private String passwordHash;

    /** 昵称。 */
    private String nickname;

    /** 头像 URL/key。 */
    private String avatarUrl;

    /** 邮箱。 */
    private String email;

    /** 手机号。 */
    private String phone;

    /** 状态：1正常，0禁用。 */
    private Integer status;

    /** 最后登录时间。 */
    private LocalDateTime lastLoginAt;

    /** 创建时间。 */
    private LocalDateTime createdAt;

    /** 更新时间。 */
    private LocalDateTime updatedAt;
}
