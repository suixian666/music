/**
 * 通用层。
 *
 * <p>职责：统一响应结构、错误码与异常、链路上下文、通用工具、常量与枚举。</p>
 *
 * <p>调用约束：本层不依赖任何其他业务模块，也不依赖 Spring Web；
 * 仅允许被 api / infra / openapi / bootstrap 层依赖。</p>
 *
 * @author aigw
 * @since 1.0.0
 */
package com.nuc.music.common;
