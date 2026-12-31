package org.andhub.sms.ipc;

parcelable IpcReadMessage {
    String id;
    @nullable String timestamp;
    @nullable String direction;
    @nullable String sender;
    @nullable String simId;
    @nullable String body;
}
