package org.andhub.sms.ipc;

import org.andhub.sms.ipc.IpcHello;
import org.andhub.sms.ipc.IpcAccess;
import org.andhub.sms.ipc.IpcQuery;
import org.andhub.sms.ipc.IpcPage;
import org.andhub.sms.ipc.IpcReadQuery;
import org.andhub.sms.ipc.IpcReadPage;
import org.andhub.sms.ipc.IpcReadAccess;
import org.andhub.sms.ipc.IpcPairingProposal;
import org.andhub.sms.ipc.IpcSendResult;

interface IAndHubSms {
    const int OK = 0;
    const int ACCESS_DENIED = 1;
    const int BAD_REQUEST = 2;
    const int UNSUPPORTED_VERSION = 3;
    const int SERVICE_UNAVAILABLE = 4;
    const int BUSY = 5;
    const int NOT_FOUND = 6;
    const int INVALID_CURSOR = 7;
    const int ACTION_APPROVAL_REQUIRED = 8;
    const int IDEMPOTENCY_CONFLICT = 9;
    const int ACTION_EXPIRED = 10;
    const int SIM_UNAVAILABLE = 11;

    IpcHello negotiate(int major, int minMinor, int maxMinor) = 1;
    @nullable String requestPairing() = 2;
    @nullable String requestScopedPairing(in IpcPairingProposal proposal) = 3;
    IpcAccess getAccess(String session) = 13;
    IpcReadAccess getQueryAccess(String session) = 14;
    IpcPage listMessages(String session, in IpcQuery request) = 21;
    IpcPage getMessage(String session, String messageId) = 23;
    IpcReadPage queryMessages(String session, in IpcReadQuery request) = 26;
    IpcReadPage queryMessage(String session, String messageId, @nullable String simId, in @nullable String[] fields) = 27;
    IpcSendResult prepareDraft(String session, String recipient, String body, String simId, String idempotencyKey) = 30;
    IpcSendResult sendDraft(String session, String draftId, String idempotencyKey) = 31;
    IpcSendResult getSendStatus(String session, String actionId) = 32;
    IpcSendResult sendSms(String session, String recipient, String body, String simId, String idempotencyKey) = 33;
    IpcReadAccess getSendAccess(String session) = 34;
}
