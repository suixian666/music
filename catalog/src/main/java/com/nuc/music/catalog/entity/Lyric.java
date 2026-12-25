package com.nuc.music.catalog.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 歌词行实体，对应 {@code lyric}。
 */
@Data
@TableName("lyric")
public class Lyric implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键。 */
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 歌曲 ID。 */
    private Long songId;

    /** 行号，从 1 开始。 */
    private Integer lineNo;

    /** 该行开始时间（秒）。 */
    private BigDecimal startSec;

    /** 歌词内容。 */
    private String content;
}
