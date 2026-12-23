package com.example.aeron.spring.common.base

import spock.lang.Specification

import static com.example.aeron.spring.common.base.BaseErrorCode.*

class ErrorCodeSpec extends Specification {
    private static class Custom implements ErrCode {
        int code
        String msg = '自定义错误'
    }

    def "平台错误码唯一且成功码为零"() {
        given:
        def codes = BaseErrorCode.values().collect { ServerRsp.of(it, null).code }

        expect:
        codes.toSet().size() == codes.size()
        ServerRsp.success(null).code == 0
        METHOD_NOT_ALLOWED.msg == '请求格式非法'
    }

    def "平台错误 #error 对应固定错误码 #expected"() {
        expect:
        ServerRsp.fail(error).code == expected

        where:
        error                  | expected
        VALIDATION_FAILED      | 100400
        INTERNAL_ERROR         | 100500
        UNAUTHORIZED           | 100001
        SYSTEM_FAILURE         | 99999
        SIGNATURE_INVALID      | 99998
        INVALID_JSON           | 99997
        CONTENT_TOO_LARGE      | 99996
        UNSUPPORTED_MEDIA_TYPE | 99995
        QUEUE_FULL             | 99994
        SERVICE_UNAVAILABLE    | 99993
        SNAPSHOT_BUSY          | 99992
        METHOD_NOT_ALLOWED     | 99991
    }

    def "自定义错误码为零时也不能构造业务异常"() {
        given:
        def error = new Custom(code: 0)
        def cause = new RuntimeException('cause')

        when:
        error.exception()

        then:
        thrown(IllegalArgumentException)

        when:
        error.exception(cause)

        then:
        thrown(IllegalArgumentException)

        when:
        error.exception([orderId: 1])

        then:
        thrown(IllegalArgumentException)

        when:
        new BizException(error, [orderId: 1], cause)

        then:
        thrown(IllegalArgumentException)
    }

    def "异常创建后错误码、消息与扩展字段不受调用方修改影响"() {
        given:
        def source = new Custom(code: 30001)
        def details = [orderId: 42]
        def cause = new IllegalStateException('internal')
        def error = new BizException(source, details, cause)

        when:
        source.code = 0
        source.msg = '修改后的消息'
        details.orderId = 99
        def response = ServerRsp.from(error)

        then:
        error.cause.is(cause)
        error.code == 30001
        error.msg == '自定义错误'
        error.message == error.msg
        response.code == 30001
        response.msg == '自定义错误'
        response.data == null
        response.extendData == [orderId: '42']

        when:
        error.extendData.put('orderId', 88)

        then:
        thrown(UnsupportedOperationException)
    }

    def "Java 原生序列化跳过不可序列化的扩展值，反序列化后仍能构造响应"() {
        given:
        def error = SYSTEM_FAILURE.exception([detail: new Object()])
        def bytes = new ByteArrayOutputStream()

        when:
        bytes.withObjectOutputStream { it.writeObject(error) }
        def restored = new ByteArrayInputStream(bytes.toByteArray()).withObjectInputStream { it.readObject() }

        then:
        error.extendData.containsKey('detail')
        restored.code == error.code
        restored.msg == error.msg
        restored.message == error.message
        restored.extendData == [:]
        ServerRsp.from(restored).extendData == [:]
    }

    def "未提供扩展字段时保留空数据和可选的异常链"() {
        given:
        def cause = new IllegalStateException('internal')

        expect:
        SYSTEM_FAILURE.exception().extendData == [:]
        SYSTEM_FAILURE.exception().cause == null
        SYSTEM_FAILURE.exception(cause).cause.is(cause)
        ServerRsp.from(SYSTEM_FAILURE.exception(cause)).extendData == [:]
    }

    def "业务数据与响应扩展字段互相独立"() {
        given:
        def fields = [redirectUrl: '/unlock']
        def response = ServerRsp.of(SUCCESS, [orderId: 42], fields)

        when:
        fields.clear()

        then:
        response.data == [orderId: 42]
        response.extendData == [redirectUrl: '/unlock']
        ServerRsp.success(42).extendData == [:]
        ServerRsp.fail(SYSTEM_FAILURE).extendData == [:]
    }

    def "自定义错误码 #code 不受号段约定限制"() {
        given:
        def error = new Custom(code: code)

        expect:
        ServerRsp.fail(error).code == code
        error.exception().code == code

        where:
        code << [-1, 1, 9999, 99998, 100400, 200100, 200150, 200199, 1000000]
    }
}
