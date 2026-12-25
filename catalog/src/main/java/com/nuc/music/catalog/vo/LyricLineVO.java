package com.nuc.music.catalog.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 歌词行出参，按设计文档序列化为 {@code [startSec, content]} 二元组。
 */
@Data
@JsonFormat(shape = JsonFormat.Shape.ARRAY)
public class LyricLineVO {

    /** 该行开始时间（秒）。 */
    private BigDecimal startSec;

    /** 歌词内容。 */
    private String content;
}
