package com.nuc.music.common.log;

/**
 * 日志消息投递器。
 *
 * <p>业务侧只依赖本接口：开启 Kafka 时投递到日志服务落库，未开启或投递失败时执行兜底逻辑
 * （通常是直接写日志库）。实现类由业务模块提供。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
public interface LogPublisher {

    /** 消息类型：调用明细。 */
    String TYPE_CALL_DETAIL = "call_detail";

    /** 消息类型：路由日志。 */
    String TYPE_ROUTE_LOG = "route_log";

    /** 消息类型：切换/降级日志。 */
    String TYPE_SWITCH_LOG = "switch_log";

    /** 消息类型：阻断日志。 */
    String TYPE_BLOCK_LOG = "block_log";

    /** 消息类型：预警记录。 */
    String TYPE_ALERT_RECORD = "alert_record";

    /** 消息类型：配置下发日志。 */
    String TYPE_SYNC_LOG = "sync_log";

    /** 消息类型：操作日志。 */
    String TYPE_OP_LOG = "op_log";

    /** 消息类型：节点运行指标。 */
    String TYPE_NODE_METRIC = "node_metric";

    /**
     * 是否启用 Kafka 投递。
     *
     * @return true 表示启用
     */
    boolean isEnabled();

    /**
     * 投递一条日志消息。
     *
     * @param type      消息类型
     * @param key       分区键
     * @param payload   日志实体
     * @param onFailure 投递失败或未启用时的兜底逻辑
     */
    void publish(String type, String key, Object payload, Runnable onFailure);
}
