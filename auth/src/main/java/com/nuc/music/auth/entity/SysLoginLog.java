package com.nuc.music.auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 登录日志实体，对应 {@code sys_login_log}。
 */
@Data
@TableName("sys_login_log")
public class SysLoginLog implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 日志ID。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 用户ID，失败时可为空。 */
    private Long userId;

    /** 登录名。 */
    private String username;

    /** 客户端IP。 */
    private String ip;

    /** 浏览器UA。 */
    private String userAgent;

    /** 结果：1成功，0失败。 */
    private Integer result;

    /** 创建时间。 */
    private LocalDateTime createdAt;
}
