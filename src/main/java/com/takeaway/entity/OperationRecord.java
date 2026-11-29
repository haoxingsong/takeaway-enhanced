package com.takeaway.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 操作日志实体（对应 operation_log 表）
 */
@Data
@TableName("operation_log")
public class OperationRecord implements Serializable {

    /** 主键 */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /** 业务模块 */
    private String module;

    /** 操作描述 */
    private String description;

    /** 方法签名 */
    private String method;

    /** 请求参数（截断） */
    private String params;

    /** 操作人ID */
    private Long operatorId;

    /** 操作人账号 */
    private String operatorName;

    /** 耗时（毫秒） */
    private Long costTime;

    /** 是否成功：1成功 0失败 */
    private Integer success;

    /** 异常信息 */
    private String errorMsg;

    /** 创建时间 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
