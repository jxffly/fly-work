package com.example.aeron.spring.autoconfigure.framework

import spock.lang.Specification

class ApiExceptionAdviceSpec extends Specification {
    private final ApiExceptionAdvice advice = new ApiExceptionAdvice()

    def "不支持的请求方法返回专用错误码"() {
        when:
        def response = advice.invalidMethod()

        then:
        response.code == 99991
        response.msg == '请求格式非法'
        response.data == null
    }

    def "未知异常不向调用方泄露内部原因"() {
        given:
        def cause = new IllegalStateException('test root cause')

        when:
        def response = advice.unexpected(new RuntimeException('test outer failure', cause))

        then:
        response.code == 100500
        response.msg == '系统错误'
        response.data == null
    }
}
