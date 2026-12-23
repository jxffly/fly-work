package com.example.aeron.spring.common.base;

import java.util.Map;

/** 业务模块实现该接口即可复用标准异常和响应，消息必须可安全返回给调用者。 */
public interface ErrCode {
    /** 整数码，0 表示成功。各模块按约定分配号段。 */
    int getCode();

    String getMsg();

    default BizException exception() {
        return new BizException(this);
    }

    default BizException exception(Map<String, ?> details) {
        return new BizException(this, details);
    }

    default BizException exception(Throwable cause) {
        return new BizException(this, cause);
    }
}
