package com.scholarmba.ai.project.security;

public interface CurrentActorProvider {
    ActorIdentity currentActor();
    default java.util.Set<String> roles(ActorIdentity actor) { return java.util.Set.of(); }
}
