package org.andhub.sms.ipc;

parcelable IpcReadAccess {
    int status;
    long fromInclusive;
    long untilExclusive;
    @nullable String sim1;
    @nullable String sim2;
    @nullable String[] senders;
    boolean allSenders;
    @nullable String[] directions;
    @nullable String[] fields;
    @nullable String[] operations;
    boolean verification;
}
