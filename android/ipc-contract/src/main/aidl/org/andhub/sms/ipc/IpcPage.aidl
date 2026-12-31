package org.andhub.sms.ipc;

import org.andhub.sms.ipc.IpcMessage;

parcelable IpcPage {
    int status;
    @nullable IpcMessage[] messages;
    @nullable String nextCursor;
}
