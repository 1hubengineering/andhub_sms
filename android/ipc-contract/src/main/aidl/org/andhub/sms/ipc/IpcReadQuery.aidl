package org.andhub.sms.ipc;

parcelable IpcReadQuery {
    long fromInclusive;
    long untilExclusive;
    int limit;
    @nullable String[] senders;
    @nullable String[] fields;
    @nullable String direction;
    @nullable String simId;
    @nullable String cursor;
    @nullable String query;
}
