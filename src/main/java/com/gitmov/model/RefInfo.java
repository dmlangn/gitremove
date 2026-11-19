package com.gitmov.model;

public final class RefInfo {
    public enum Type { BRANCH, TAG }

    private final String name;
    private final String objectId;
    private final Type type;

    public RefInfo(String name, String objectId, Type type) {
        this.name = name;
        this.objectId = objectId;
        this.type = type;
    }

    public String getName() { return name; }
    public String getObjectId() { return objectId; }
    public Type getType() { return type; }
    public String fullRef() {
        return (type == Type.BRANCH ? "refs/heads/" : "refs/tags/") + name;
    }
}
