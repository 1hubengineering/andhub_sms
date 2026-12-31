package org.andhub.sms.ipc;

parcelable IpcPairingProposal {
    @nullable String[] senders;
    boolean allSenders;
    @nullable int[] slots;
    @nullable String[] directions;
    @nullable String[] fields;
    @nullable String[] operations;
    boolean verification;
    long fromInclusive;
    long untilExclusive;
}
