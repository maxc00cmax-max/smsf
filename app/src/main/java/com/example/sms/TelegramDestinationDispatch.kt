package com.example.sms

import com.example.data.ForwardingConfig
import com.example.data.SmsDispatchEntity
import com.example.data.channel.ChannelSendResult
import com.example.data.channel.TelegramCredentials

internal object TelegramDestinationDispatch {
    suspend fun send(
        row: SmsDispatchEntity,
        config: ForwardingConfig,
        transport: suspend (TelegramCredentials) -> ChannelSendResult
    ): ChannelSendResult {
        val credentials = config.enabledDestinations().firstOrNull { it.id == row.destinationId }
            ?.telegramCredentials()
            ?: return ChannelSendResult.Rejected("destination_unavailable")
        return transport(credentials)
    }
}
