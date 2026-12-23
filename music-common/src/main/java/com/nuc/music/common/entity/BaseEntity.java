package com.nuc.music.common.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 实体基类。
 *
 * <p>统一约定所有业务实体继承本类：11 个公共字段（主键、租户、审计、逻辑删除、
 * 乐观锁、3 个扩展字段）与《智能路由数据表设计说明书》2.3 节完全一致。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
@Data
public abstract class BaseEntity implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键，雪花 ID。 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户 ID，0 表示平台级。 */
    @TableField(fill = FieldFill.INSERT)
    private Long tenantId;

    /** 创建人账号。 */
    @TableField(fill = FieldFill.INSERT)
    private String creator;

    /** 创建时间。 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /** 最后更新人账号。 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updater;

    /** 最后更新时间。 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /** 逻辑删除标记：0 未删除，1 已删除。 */
    @TableLogic(value = "0", delval = "1")
    @TableField(fill = FieldFill.INSERT)
    private Integer deleted;

    /** 乐观锁版本号。 */
    @Version
    @TableField(fill = FieldFill.INSERT)
    private Integer rowVersion;

    /** 扩展字段 1。 */
    private String extAttr1;

    /** 扩展字段 2。 */
    private String extAttr2;

    /** 扩展字段 3。 */
    private String extAttr3;
}
