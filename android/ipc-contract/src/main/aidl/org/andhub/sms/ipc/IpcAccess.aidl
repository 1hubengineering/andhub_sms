package org.andhub.sms.ipc;

parcelable IpcAccess {
    int status;
    long fromInclusive;
    long untilExclusive;
    boolean transactionsOnly;
}
