package com.rte.server.amf;

import com.rte.server.py.PyDict;

/** An AMF object carrying a class alias (pyamf TypedObject). */
public class AmfTypedObject extends PyDict {
    public String className;

    public AmfTypedObject() { super(); }

    public AmfTypedObject(String className) {
        super();
        this.className = className;
    }
}
