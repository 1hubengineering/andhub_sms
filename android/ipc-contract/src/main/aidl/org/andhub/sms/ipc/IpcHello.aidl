package org.andhub.sms.ipc;

parcelable IpcHello {
    int status;
    int major;
    int minor;
    @nullable String session;
}
