package com.nuc.music.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 歌手表实体，对应 {@code artist}。
 */
@Data
@TableName("artist")
public class Artist implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 歌手 ID。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 名称。 */
    private String name;

    /** 头像 URL/key。 */
    private String avatarUrl;

    /** 简介。 */
    private String bio;

    /** 地区。 */
    private String region;

    /** 创建时间。 */
    private LocalDateTime createdAt;
}
