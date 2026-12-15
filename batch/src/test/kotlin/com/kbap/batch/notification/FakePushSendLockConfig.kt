package com.kbap.batch.notification

import com.kbap.common.port.push.PushSendLock
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import java.util.concurrent.ConcurrentHashMap

class FakePushSendLock : PushSendLock {
    val owners = ConcurrentHashMap<Long, String>()

    override fun tryAcquire(notificationIds: Collection<Long>, owner: String): Set<Long> =
        notificationIds.filterTo(linkedSetOf()) { owners.putIfAbsent(it, owner) == null }

    override fun stillOwned(notificationIds: Collection<Long>, owner: String): Set<Long> =
        notificationIds.filterTo(linkedSetOf()) { owners[it] == owner }

    override fun release(notificationIds: Collection<Long>, owner: String) {
        notificationIds.forEach { owners.remove(it, owner) }
    }
}

@TestConfiguration
class FakePushSendLockConfig {
    @Bean
    @Primary
    fun fakePushSendLock(): FakePushSendLock = FakePushSendLock()
}
