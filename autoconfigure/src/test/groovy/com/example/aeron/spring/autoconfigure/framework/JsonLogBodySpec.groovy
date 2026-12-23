package com.example.aeron.spring.autoconfigure.framework

import spock.lang.Specification

import static com.example.aeron.spring.autoconfigure.framework.MaskMode.*
import static java.nio.charset.StandardCharsets.UTF_8

class JsonLogBodySpec extends Specification {
    private static JsonLogBody capture(String json, int limit, boolean response) {
        def body = new JsonLogBody(limit, response)
        byte[] bytes = json.getBytes(UTF_8)
        for (int i = 0; i < bytes.length; i++) body.write(bytes, i, 1)
        body
    }

    def "跨块写入和日志转义不改变正文原始字节数"() {
        given:
        def json = '{"title":"中😀|%&+=\u0085\u2028\u2029","last":123}'
        def text = LogFields.escape(json)
        int size = json.getBytes(UTF_8).length

        expect:
        capture(json, text.getBytes(UTF_8).length, response).finish(REMOVE) == new LogFields.Detail(text, size, false)
        capture(json, size, response).finish(REMOVE) == new LogFields.Detail('-', size, true)
        capture(json, 3, response).finish(REMOVE) == new LogFields.Detail('-', size, true)

        where:
        response << [false, true]
    }

    def "分块扩容能容纳本次写入且遵守 #limit 字节上限"() {
        given:
        def body = new JsonLogBody(limit, false)
        byte[] bytes = '{"id":1234}'.getBytes(UTF_8)

        when:
        body.write(bytes, 0, 2)
        body.write(bytes, 2, 6)
        body.write(bytes, 8, bytes.length - 8)

        then:
        body.finish(REMOVE) == new LogFields.Detail(text, bytes.length, truncated)

        where:
        limit | text          | truncated
        11    | '{"id":1234}' | false
        10    | '-'           | true
    }

    def "嵌套和转义字段名也执行脱敏，非法正文整列隐藏"() {
        given:
        def json = '{"code":0,"nested":[{"api_key":"secret"}],"to\\u006ben":123456,"id":9}'

        expect:
        capture(json, 256, true).finish(REMOVE).text() ==
            '{"code":0,"nested":[{"api_key":"******"}],"to\\u006ben":"******","id":9}'
        capture('{"token":[1,2],"ok":1}', 256, false).finish(PARTIAL).text() == '{"token":"******","ok":1}'
        capture('{"broken":', 256, false).finish(REMOVE).text() == '-'
    }

    def "部分脱敏以四个和五个码点为边界"() {
        expect:
        PARTIAL.maskValue(value) == expected

        where:
        value          | expected
        null           | '******'
        ''             | '******'
        '😀'           | '******'
        '😀😀😀'       | '******'
        '😀中a😊'      | '******'
        '😀😀😀😀'     | '******'
        '12345'        | '12******45'
        '一二三四五'   | '一二******四五'
        '😀😊中🚀🌍'   | '😀😊******🚀🌍'
    }

    def "部分脱敏按 Unicode 码点保留首尾并重新检查长度"() {
        given:
        def json = '{"phone":13812345678,"password":"a"}'
        def expected = '{"phone":"13******78","password":"******"}'

        expect:
        PARTIAL.maskValue('😀中123文😊') == '😀中******文😊'
        PARTIAL.maskValue('1234') == '******'
        capture(json, 128, false).finish(PARTIAL).text() == expected
        capture(json, json.length(), false).finish(PARTIAL) == new LogFields.Detail('-', json.length(), true)
    }

    def "脱敏、转义与无效 JSON 不改变原始长度"() {
        expect:
        capture(json, 128, response).finish(REMOVE) == new LogFields.Detail(text, json.getBytes(UTF_8).length, false)

        where:
        json                            | response | text
        '{"token":"very-long-secret"}'  | false    | '{"token":"******"}'
        '{"name":"A|B"}'                | true     | '{"name":"A%7CB"}'
        '{"broken":'                    | true     | '-'
        ''                              | false    | '-'
    }

    def "后置的顶层业务码与嵌套敏感字段分别处理"() {
        given:
        def json = '{"data":{"code":7,"ToKeN":"abc","tokenCount":9,"phoneType":"home"},"code":100400}'
        def body = capture(json, 256, true)

        when:
        def detail = body.finish(REMOVE)

        then:
        detail.text() == '{"data":{"code":7,"ToKeN":"******","tokenCount":9,"phoneType":"home"},"code":100400}'
        body.businessCode() == '100400'
    }

    def "标准响应从 data 开始脱敏并保留外层字段和格式"() {
        given:
        def body = capture(json, 256, true)

        when:
        def detail = body.finish(REMOVE)

        then:
        body.businessCode() == '0'
        detail.text() == json.replace('secret', '******')

        where:
        json << [
            '{"code":0,"data":{"token":"secret","code":12},"msg":"ok"}',
            '{"code":0, "msg":"ok", "data":[{"phone":"secret"}]}',
            '{"code":0,"msg":"ok","data":null}',
            '{"code":0,"data":1,"token":"secret"}',
            '{"code":0,"token":"secret","data":{}}'
        ]
    }

    def "仅响应根对象的整数 code 作为业务码"() {
        given:
        def body = capture(json, 256, response)

        when:
        def detail = body.finish(REMOVE)

        then:
        body.businessCode() == expected
        detail.text() == json

        where:
        json                                | response | expected
        '{"code":1}'                        | false    | '-'
        '{"code":"1"}'                      | true     | '-'
        '[{"code":7}]'                      | true     | '-'
        '{"data":{"code":7}}'               | true     | '-'
        '{"data":[{"code":7}],"code":-1}'   | true     | '-1'
    }

    def "关闭详情后只提取顶层业务码"() {
        given:
        def body = capture('{"data":{"code":12},"code":100400}', 0, true)

        expect:
        body.finish(REMOVE) == LogFields.Detail.DISABLED
        body.businessCode() == '100400'
    }

    def "响应超限后保留业务码和完整长度"() {
        given:
        def json = '{"code":0,"data":"' + 'a'.repeat(100000) + '"}'
        def body = capture(json, 16, true)

        expect:
        body.finish(REMOVE) == new LogFields.Detail('-', json.length(), true)
        body.businessCode() == '0'
    }

    def "截断的响应前缀中没有顶层业务码时只记录原始长度"() {
        given:
        def json = '{"data":{"code":7,"note":"' + 'a'.repeat(300) + '"},"code":0}'
        def body = capture(json, 16, true)

        expect:
        body.finish(REMOVE) == new LogFields.Detail('-', json.length(), true)
        body.businessCode() == '-'
    }

    def "正文不完整或包含多个根值时不输出部分脱敏内容"() {
        expect:
        capture(json, 256, false).finish(REMOVE) == new LogFields.Detail('-', json.length(), false)

        where:
        json << ['{"token":"secret","id":', '{"token":"secret"} {}', '[{"token":"secret"}] []']
    }

    def "重置后丢弃上一份响应和业务码"() {
        given:
        def body = capture('{"code":100500}', 32, true)

        when:
        body.reset()
        byte[] bytes = '[1,2]'.getBytes(UTF_8)
        body.write(bytes, 0, bytes.length)

        then:
        body.finish(REMOVE).text() == '[1,2]'
        body.businessCode() == '-'
    }

    def "只采集未压缩的 JSON"() {
        expect:
        JsonLogBody.isUncompressedJson('application/problem+json; charset=UTF-8', null)
        !JsonLogBody.isUncompressedJson('application/octet-stream', null)
        !JsonLogBody.isUncompressedJson('application/json', 'gzip')
    }
}
