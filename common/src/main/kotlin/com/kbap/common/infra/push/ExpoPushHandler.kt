package com.kbap.common.infra.push

import com.kbap.common.domain.notification.PreparedPush
import com.kbap.common.domain.notification.PushDispatchResult
import com.kbap.common.domain.notification.PushDispatchService
import com.kbap.common.domain.notification.PushOutcome
import com.kbap.common.domain.notification.PushRequest
import com.kbap.common.port.push.PushClient
import com.kbap.common.port.push.PushHandler
import com.kbap.common.port.push.PushMessage
import com.kbap.common.port.push.PushSendLock
import java.util.UUID

class ExpoPushHandler(
    private val dispatchService: PushDispatchService,
    private val pushClient: PushClient,
    private val sendLock: PushSendLock,
    private val instanceId: String,
) : PushHandler {
    override fun send(request: PushRequest): PushDispatchResult = sendNow(dispatchService.prepare(request))

    override fun prepare(request: PushRequest): PreparedPush = dispatchService.prepare(request)

    override fun deliver(prepared: PreparedPush): PushDispatchResult {
        if (prepared.isEmpty()) return EMPTY
        val owner = "$instanceId:${UUID.randomUUID()}"
        val locked = sendLock.tryAcquire(prepared.notificationIds, owner)
        try {
            val unsent = dispatchService.undispatchedNotificationIds(locked)
            return sendNow(prepared.only(sendLock.stillOwned(unsent, owner)))
        } finally {
            sendLock.release(locked, owner)
        }
    }

    private fun sendNow(prepared: PreparedPush): PushDispatchResult {
        if (prepared.isEmpty()) return EMPTY
        val tickets = pushClient.send(
            prepared.messages.map {
                PushMessage(it.to, it.title, it.body, it.data, channelId = it.channelId, ttlSeconds = it.ttlSeconds, collapseId = it.collapseId)
            },
        )
        return dispatchService.record(prepared, tickets.map { PushOutcome(it.ok, it.id, it.error, it.retryable) })
    }

    private companion object {
        val EMPTY = PushDispatchResult(sent = 0, failed = 0)
    }
}
