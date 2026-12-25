package com.nuc.music.catalog.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 歌词行入参，按设计文档接收 {@code [startSec, content]} 二元组。
 */
@Data
@JsonFormat(shape = JsonFormat.Shape.ARRAY)
public class LyricLineDTO {

    /** 该行开始时间（秒）。 */
    private BigDecimal startSec;

    /** 歌词内容。 */
    private String content;
}
