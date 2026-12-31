package org.andhub.sms.ipc;

parcelable IpcQuery {
    long fromInclusive;
    long untilExclusive;
    int limit;
    @nullable String sender;
    @nullable String cursor;
}
