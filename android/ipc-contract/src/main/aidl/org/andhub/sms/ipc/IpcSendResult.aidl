package org.andhub.sms.ipc;

parcelable IpcSendResult {
    int status;
    @nullable String draftId;
    @nullable String actionId;
    @nullable String state;
    long expiresAt;
}
