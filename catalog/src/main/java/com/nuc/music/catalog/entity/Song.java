package com.nuc.music.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 歌曲表实体，对应 {@code song}。
 */
@Data
@TableName("song")
public class Song implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 歌曲 ID。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 歌名。 */
    private String title;

    /** 所属专辑 ID。 */
    private Long albumId;

    /** 封面对象 key。 */
    private String coverObjectKey;

    /** 音频对象 key。 */
    private String audioObjectKey;

    /** 音源状态：NORMAL 可用 / UNAVAILABLE 不可用。 */
    private String audioStatus;

    /** 时长（秒）。 */
    private Integer durationSec;

    /** 每分钟拍数。 */
    private Integer bpm;

    /** 发行年份。 */
    private Integer releaseYear;

    /** 授权类型：CC0 / CC_BY / AUTHORIZED / OWN。 */
    private String licenseType;

    /** 授权来源链接。 */
    private String licenseSourceUrl;

    /** 授权说明。 */
    private String licenseNote;

    /** 上下架状态：1 上架 / 0 下架。 */
    private Integer status;

    /** 创建时间。 */
    private LocalDateTime createdAt;

    /** 更新时间。 */
    private LocalDateTime updatedAt;
}
