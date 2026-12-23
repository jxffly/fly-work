package com.example.aeron.spring.autoconfigure

import spock.lang.Specification
import com.example.aeron.spring.autoconfigure.client.TradingClient
import com.example.aeron.spring.autoconfigure.node.MemberRuntime
import com.example.aeron.spring.autoconfigure.config.*
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import org.springframework.context.annotation.AnnotationConfigApplicationContext

import java.time.Duration

class ConfigurationSpec extends Specification {
    def "未开启服务时不启动客户端或节点"() {
        given:
        def context = new AnnotationConfigApplicationContext(TradingAutoConfiguration)

        expect:
        context.getBeansOfType(TradingClient).isEmpty()
        context.getBeansOfType(MemberRuntime).isEmpty()

        cleanup:
        context?.close()
    }

    def "绑定覆盖值时保留其余默认配置"() {
        given:
        def source = new MapConfigurationPropertySource([
            'trading.client.request-timeout': '720ms',
            'trading.client.max-in-flight': '17'
        ])
        def binder = new Binder([source])

        when:
        def settings = binder.bind('trading.client', ClientSettings).get()

        then:
        settings.requestTimeout() == Duration.ofMillis(720)
        settings.maxInFlight() == 17
        settings.queueCapacity() == 1024
    }

    def "非法拓扑与持久化参数在初始化时失败"() {
        when:
        new Topology(['a', 'b'], 31000)

        then:
        thrown(IllegalArgumentException)

        when:
        new NodeSettings(0, null, 5, '16m')

        then:
        thrown(IllegalArgumentException)
    }
}
