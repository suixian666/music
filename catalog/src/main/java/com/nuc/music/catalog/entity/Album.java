package com.nuc.music.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 专辑表实体，对应 {@code album}。
 */
@Data
@TableName("album")
public class Album implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 专辑 ID。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 专辑名。 */
    private String title;

    /** 主歌手 ID。 */
    private Long artistId;

    /** 封面对象 key。 */
    private String coverObjectKey;

    /** 发行年份。 */
    private Integer releaseYear;

    /** 创建时间。 */
    private LocalDateTime createdAt;
}
