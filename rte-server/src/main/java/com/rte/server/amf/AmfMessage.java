package com.rte.server.amf;

import java.util.ArrayList;
import java.util.List;

/** Flash Remoting envelope. */
public class AmfMessage {
    public int version;
    public List<AmfHeader> headers = new ArrayList<>();
    public List<AmfBody> bodies = new ArrayList<>();

    public AmfMessage() {}

    public AmfMessage(int version) { this.version = version; }
}
