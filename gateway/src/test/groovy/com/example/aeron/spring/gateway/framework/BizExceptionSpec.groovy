package com.example.aeron.spring.gateway.framework

import spock.lang.Specification
import jakarta.servlet.http.HttpServletRequest
import com.example.aeron.spring.gateway.model.OrderErrorCode
import com.example.aeron.spring.common.base.*
import com.example.aeron.spring.autoconfigure.framework.ApiExceptionAdvice

import java.util.concurrent.ExecutionException

class BizExceptionSpec extends Specification {
    private final HttpServletRequest request = Stub(HttpServletRequest) {
        getMethod() >> 'PUT'
        getRequestURI() >> '/cluster/snapshot/auto'
    }

    private enum ExternalCode implements ErrCode {
        ACCOUNT_LOCKED

        int getCode() { 30001 }
        String getMsg() { '账户已锁定' }
    }

    def "自定义错误返回扩展字段并保留内部异常链"() {
        given:
        def cause = new RuntimeException('private details')
        def error = new BizException(ExternalCode.ACCOUNT_LOCKED, [redirectUrl: '/unlock'], cause)

        when:
        def response = new ApiExceptionAdvice().handleBizException(error)

        then:
        error.cause.is(cause)
        response.code == 30001
        response.msg == ExternalCode.ACCOUNT_LOCKED.msg
        response.data == null
        response.extendData == [redirectUrl: '/unlock']
    }

    def "异步业务异常保留原错误码和订单号"() {
        given:
        def error = OrderErrorCode.ORDER_NOT_FOUND.exception([orderId: 9])

        when:
        def response = new GatewayAdvice().unavailable(new ExecutionException(error), request)

        then:
        response.code == 20001
        response.data == null
        response.extendData == [orderId: '9']
    }

    def "网关不可用时返回标准错误并保留调用线程中断状态"() {
        when:
        def response = new GatewayAdvice().unavailable(error, request)

        then:
        response.code == 99993
        response.msg == BaseErrorCode.SERVICE_UNAVAILABLE.msg
        response.data == null
        Thread.currentThread().isInterrupted() == interrupted

        cleanup:
        Thread.interrupted()

        where:
        error                                                                | interrupted
        new IllegalStateException('No session')                              | false
        new ExecutionException(new java.util.concurrent.TimeoutException())  | false
        new InterruptedException()                                           | true
    }

    def "成功码不能构造业务异常"() {
        when:
        BaseErrorCode.SUCCESS.exception()

        then:
        thrown(IllegalArgumentException)
    }
}
