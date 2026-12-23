package dev.mongocamp.server.model.auth

/** The credentials of a request and the address of the client that sent them. */
case class AuthInputWithAddress(credentials: AuthInput, address: String) extends AuthInput
