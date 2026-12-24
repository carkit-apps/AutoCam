package com.kooo.evcam.remote.core;

/** Who can send AutoCam commands from afar. (Upstream also has DingTalk and Feishu: AutoCam leaves them out.) */
public enum RemotePlatform {
    TELEGRAM("Telegram", "telegram");

    private final String displayName;
    private final String id;

    RemotePlatform(String displayName, String id) {
        this.displayName = displayName;
        this.id = id;
    }

    public String getDisplayName() { return displayName; }

    public String getId() { return id; }
}
