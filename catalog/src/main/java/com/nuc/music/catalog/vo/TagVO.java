package com.nuc.music.catalog.vo;

import lombok.Data;

/**
 * 标签列表项。
 */
@Data
public class TagVO {

    /** 标签 ID。 */
    private Long id;

    /** 名称。 */
    private String name;

    /** 类型：GENRE / LANGUAGE / SCENE。 */
    private String type;
}
