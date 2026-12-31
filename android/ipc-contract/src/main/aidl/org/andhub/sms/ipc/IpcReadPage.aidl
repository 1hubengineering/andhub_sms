package org.andhub.sms.ipc;

import org.andhub.sms.ipc.IpcReadMessage;

parcelable IpcReadPage {
    int status;
    @nullable IpcReadMessage[] messages;
    @nullable String nextCursor;
}
