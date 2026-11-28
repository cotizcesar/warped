package com.warped.ui.endpoints

import com.warped.data.remote.provider.EndpointProbe

/** Result of the endpoint form's "Test connection" button. */
sealed interface EndpointFormTest {
    data object Idle : EndpointFormTest
    data object Running : EndpointFormTest
    data class Success(val modelCount: Int) : EndpointFormTest
    data class Failed(val failure: EndpointProbe.Failure, val httpCode: Int? = null) : EndpointFormTest

    companion object {
        fun from(outcome: EndpointProbe.Outcome): EndpointFormTest = when (outcome) {
            is EndpointProbe.Outcome.Success -> Success(outcome.modelIds.size)
            is EndpointProbe.Outcome.Error -> Failed(outcome.failure, outcome.httpCode)
        }
    }
}
