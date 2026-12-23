package com.example.aeron.spring.common.constants

import spock.lang.Specification

class SnapshotIntervalSpec extends Specification {
    def "快照间隔 #seconds 秒的配置合法性为 #valid"() {
        expect:
        SnapshotInterval.isConfigurable(seconds) == valid

        where:
        seconds                        | valid
        SnapshotInterval.UNINITIALIZED | false
        0                              | true
        86_400                         | true
        86_401                         | false
    }
}
