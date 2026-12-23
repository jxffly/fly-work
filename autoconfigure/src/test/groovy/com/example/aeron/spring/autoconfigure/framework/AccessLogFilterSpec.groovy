package com.example.aeron.spring.autoconfigure.framework

import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import spock.lang.Specification

import static com.example.aeron.spring.autoconfigure.framework.AccessLogFilter.formatQueryParams
import static com.example.aeron.spring.autoconfigure.framework.MaskMode.*
import static java.nio.charset.StandardCharsets.UTF_8

class AccessLogFilterSpec extends Specification {
    def "未配置白名单时默认不记录任何路径的正文"() {
        given:
        def source = new MapConfigurationPropertySource([
                'trading.access-log.request-enabled': 'true',
                'trading.access-log.response-enabled': 'true'
        ])

        when:
        def settings = new Binder([source]).bind('trading.access-log', AccessLogFilter.Settings).get()

        then:
        settings.requestAllowlist().isEmpty()
        settings.responseAllowlist().isEmpty()
    }

    def "查询参数脱敏后保留重复键和原始顺序"() {
        given:
        def query = 'token=secret&id=1&%69d=2&q=a+b%2B%26%3D%7C%0A&id=&q'

        expect:
        formatQueryParams(query, 128, REMOVE).text() == 'token=******&id=1&id=2&q=a b%2B%26%3D%7C%0A&id=&q='
        formatQueryParams('token=secret', 128, REMOVE).text() == 'token=******'
    }

    def "查询串与 JSON 共用完整字段名匹配"() {
        given:
        def query = 'adminToken=a&ORDER_TOKEN=b&api-key=c&sessionId=d&%74oken=e&tokenCount=2&emailEnabled=true'

        expect:
        formatQueryParams(query, 256, REMOVE).text() ==
            'adminToken=******&ORDER_TOKEN=******&api-key=******&sessionId=******&token=******&tokenCount=2&emailEnabled=true'
    }

    def "空查询或非法编码隐藏整列"() {
        expect:
        formatQueryParams(query, 128, REMOVE) == new LogFields.Detail('-', query == null ? 0 : query.getBytes(UTF_8).length, false)

        where:
        query << [null, '', 'id=%xy', 'a=1&b=%xy']
    }

    def "忽略空键并仅按首个等号拆分"() {
        expect:
        formatQueryParams('&&=skip&flag&&q=a=b&', 128, REMOVE).text() == 'flag=&q=a%3Db'
    }

    def "查询串按解码再转义后的字节数限长"() {
        given:
        def query = 'q=%E4%B8%AD%7C'

        expect:
        formatQueryParams(query, 8, REMOVE) == new LogFields.Detail('q=中%7C', 14, false)
        formatQueryParams(query, 7, REMOVE).truncated()
        formatQueryParams('q=1&q=2', 6, REMOVE).truncated()
        formatQueryParams('q=%31%32', 4, REMOVE).text() == 'q=12'
        formatQueryParams('q=' + 'a'.repeat(100_000), 8, REMOVE).truncated()
    }

    def "折叠后保留解码和脱敏前的查询串字节数"() {
        given:
        def raw = 'a=中😀&token=SECRET_TEST&b=%7C'

        expect:
        formatQueryParams(raw, 1, REMOVE) == new LogFields.Detail('-', raw.getBytes(UTF_8).length, true)
        formatQueryParams('token=secret', 1, REMOVE) == new LogFields.Detail('-', 12, true)
        formatQueryParams('q=' + 'a'.repeat(100_000), 8, REMOVE) == new LogFields.Detail('-', 100002, true)
    }

    def "分隔符和换行符转义后可无损还原"() {
        given:
        def text = '标题|%7C\r\n&=+\t\u001f\u2028\u2029😀'

        when:
        def escaped = LogFields.escape(text)

        then:
        !escaped.matches('(?s).*[|&=\\p{Cc}\\p{Zl}\\p{Zp}].*')
        URLDecoder.decode(escaped, UTF_8) == text
    }

    def "部分脱敏固定使用六个星号"() {
        expect:
        formatQueryParams('phone=13812345678&token=abcd', 100, PARTIAL).text() == 'phone=13******78&token=******'
    }

    def "拒绝非正数长度上限"() {
        when:
        new AccessLogFilter.Settings(false, null, 0, true, null, 128, REMOVE)

        then:
        thrown(IllegalArgumentException)
    }
}
