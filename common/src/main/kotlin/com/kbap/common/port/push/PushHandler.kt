package com.kbap.common.port.push

import com.kbap.common.domain.notification.PreparedPush
import com.kbap.common.domain.notification.PushDispatchResult
import com.kbap.common.domain.notification.PushRequest

interface PushHandler {
    fun send(request: PushRequest): PushDispatchResult

    fun prepare(request: PushRequest): PreparedPush

    fun deliver(prepared: PreparedPush): PushDispatchResult
}
