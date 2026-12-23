package dev.mongocamp.server.model.auth

case class OwnPasswordUpdateRequest(password: String, currentPassword: String)
