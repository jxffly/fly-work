/**
 * 基础类型层。
 * <p>业务枚举实现 {@link com.example.aeron.spring.common.base.ErrCode}，通过 BizException 传递异常，通过 ServerRsp 返回结果。BaseErrorCode 只收录通用错误。调用方通过 ServerRsp.code 判断业务结果。</p>
 */
package com.example.aeron.spring.common.base;
