package com.kbap.common.port.push

interface PushSendLock {
    fun tryAcquire(notificationIds: Collection<Long>, owner: String): Set<Long>

    fun stillOwned(notificationIds: Collection<Long>, owner: String): Set<Long>

    fun release(notificationIds: Collection<Long>, owner: String)
}
