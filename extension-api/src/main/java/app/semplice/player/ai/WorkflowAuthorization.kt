package app.semplice.player.ai

import app.semplice.player.WriteRequest
import app.semplice.player.WriteGrant

internal typealias WorkflowAuthorization = suspend (WriteRequest) -> WriteGrant?
