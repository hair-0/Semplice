package app.semplice.player.ai

import app.semplice.player.MetadataResult
import app.semplice.player.WriteGrant

internal typealias WorkflowAuthorization = suspend (MetadataResult) -> WriteGrant?
