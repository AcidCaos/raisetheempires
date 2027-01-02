// NPRuntime: identifiers, NPObject lifetime, and JsObject - an NPObject proxy for a JavaScript
// object living in the WebView. Flash's ExternalInterface uses NPN_Evaluate/Invoke/GetProperty
// on the window and plugin-element objects; we forward those as small JS snippets that call
// helpers in assets/flash_embed.js (window.__fb).
#include "host.h"

#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <mutex>
#include <unordered_map>

namespace fh {

struct JsObject {
  NPObject base;
  int instanceId;
  int jsId;
};

namespace {

// ---------------------------------------------------------------- identifiers ----------
struct Ident {
  bool isString;
  std::string str;
  int32_t num;
};
std::mutex g_identMu;
std::unordered_map<std::string, Ident*> g_strIdents;
std::unordered_map<int32_t, Ident*> g_intIdents;

NPIdentifier npn_getstringidentifier(const NPUTF8* name) {
  if (!name) return nullptr;
  std::lock_guard<std::mutex> lock(g_identMu);
  auto it = g_strIdents.find(name);
  if (it != g_strIdents.end()) return it->second;
  auto* id = new Ident{true, name, 0};
  g_strIdents[name] = id;
  return id;
}

void npn_getstringidentifiers(const NPUTF8** names, int32_t count, NPIdentifier* out) {
  for (int32_t i = 0; i < count; ++i) out[i] = npn_getstringidentifier(names[i]);
}

NPIdentifier npn_getintidentifier(int32_t v) {
  std::lock_guard<std::mutex> lock(g_identMu);
  auto it = g_intIdents.find(v);
  if (it != g_intIdents.end()) return it->second;
  auto* id = new Ident{false, std::string(), v};
  g_intIdents[v] = id;
  return id;
}

bool npn_identifierisstring(NPIdentifier id) {
  return id && static_cast<Ident*>(id)->isString;
}

NPUTF8* npn_utf8fromidentifier(NPIdentifier id) {
  if (!id || !static_cast<Ident*>(id)->isString) return nullptr;
  const std::string& s = static_cast<Ident*>(id)->str;
  auto* out = static_cast<NPUTF8*>(malloc(s.size() + 1));
  memcpy(out, s.c_str(), s.size() + 1);
  return out;
}

int32_t npn_intfromidentifier(NPIdentifier id) {
  if (!id || static_cast<Ident*>(id)->isString) return INT32_MIN;
  return static_cast<Ident*>(id)->num;
}

void AppendIdent(std::string& out, NPIdentifier id) {
  Ident* i = static_cast<Ident*>(id);
  if (!i) out += "undefined";
  else if (i->isString) AppendJsString(out, i->str.data(), i->str.size());
  else out += std::to_string(i->num);
}

// ---------------------------------------------------------------- objects ---------------
NPObject* npn_createobject(NPP npp, NPClass* cls) {
  if (!cls) return nullptr;
  NPObject* o = cls->allocate ? cls->allocate(npp, cls)
                              : static_cast<NPObject*>(malloc(sizeof(NPObject)));
  if (!o) return nullptr;
  o->_class = cls;
  o->referenceCount = 1;
  return o;
}

NPObject* npn_retainobject(NPObject* o) {
  if (o) ++o->referenceCount;
  return o;
}

void npn_releaseobject(NPObject* o) {
  if (!o || o->referenceCount == 0) return;
  if (--o->referenceCount == 0) {
    if (o->_class && o->_class->deallocate) o->_class->deallocate(o);
    else free(o);
  }
}

void npn_releasevariantvalue(NPVariant* v) {
  if (!v) return;
  if (v->type == NPVariantType_String) {
    free(const_cast<NPUTF8*>(v->value.stringValue.UTF8Characters));
  } else if (v->type == NPVariantType_Object) {
    npn_releaseobject(v->value.objectValue);
  }
  VOID_TO_NPVARIANT(*v);
}

bool npn_invoke(NPP, NPObject* o, NPIdentifier m, const NPVariant* a, uint32_t n, NPVariant* r) {
  return o && o->_class && o->_class->invoke && o->_class->invoke(o, m, a, n, r);
}
bool npn_invokedefault(NPP, NPObject* o, const NPVariant* a, uint32_t n, NPVariant* r) {
  return o && o->_class && o->_class->invokeDefault && o->_class->invokeDefault(o, a, n, r);
}
bool npn_getproperty(NPP, NPObject* o, NPIdentifier p, NPVariant* r) {
  return o && o->_class && o->_class->getProperty && o->_class->getProperty(o, p, r);
}
bool npn_setproperty(NPP, NPObject* o, NPIdentifier p, const NPVariant* v) {
  return o && o->_class && o->_class->setProperty && o->_class->setProperty(o, p, v);
}
bool npn_removeproperty(NPP, NPObject* o, NPIdentifier p) {
  return o && o->_class && o->_class->removeProperty && o->_class->removeProperty(o, p);
}
bool npn_hasproperty(NPP, NPObject* o, NPIdentifier p) {
  return o && o->_class && o->_class->hasProperty && o->_class->hasProperty(o, p);
}
bool npn_hasmethod(NPP, NPObject* o, NPIdentifier m) {
  return o && o->_class && o->_class->hasMethod && o->_class->hasMethod(o, m);
}
bool npn_enumerate(NPP, NPObject* o, NPIdentifier** ids, uint32_t* count) {
  if (!o || !o->_class || o->_class->structVersion < NP_CLASS_STRUCT_VERSION_ENUM ||
      !o->_class->enumerate)
    return false;
  return o->_class->enumerate(o, ids, count);
}
bool npn_construct(NPP, NPObject* o, const NPVariant* a, uint32_t n, NPVariant* r) {
  if (!o || !o->_class || o->_class->structVersion < NP_CLASS_STRUCT_VERSION_CTOR ||
      !o->_class->construct)
    return false;
  return o->_class->construct(o, a, n, r);
}

bool npn_evaluate(NPP npp, NPObject*, NPString* script, NPVariant* result) {
  Instance* inst = FromNPP(npp);
  if (!inst || !script) return false;
  std::string expr = "__fb.evalEnc(";
  AppendJsString(expr, script->UTF8Characters, script->UTF8Length);
  expr += ")";
  return RunJs(inst, expr, result);
}

void npn_setexception(NPObject*, const NPUTF8* message) {
  LOGW("NPN_SetException: %s", message ? message : "(null)");
}

// ---------------------------------------------------------------- JsObject class --------
Instance* InstanceOf(NPObject* o) { return FindInstance(reinterpret_cast<JsObject*>(o)->instanceId); }
int IdOf(NPObject* o) { return reinterpret_cast<JsObject*>(o)->jsId; }

std::string ArgsLiteral(const NPVariant* args, uint32_t count) {
  std::string s = "[";
  for (uint32_t i = 0; i < count; ++i) {
    if (i) s += ",";
    AppendJsLiteral(s, args[i]);
  }
  s += "]";
  return s;
}

bool RunBool(Instance* inst, const std::string& expr) {
  NPVariant r;
  VOID_TO_NPVARIANT(r);
  bool ok = RunJs(inst, expr, &r) && NPVARIANT_IS_BOOLEAN(r) && NPVARIANT_TO_BOOLEAN(r);
  npn_releasevariantvalue(&r);
  return ok;
}

NPObject* js_allocate(NPP, NPClass*) {
  auto* o = static_cast<JsObject*>(calloc(1, sizeof(JsObject)));
  return reinterpret_cast<NPObject*>(o);
}

void js_deallocate(NPObject* o) {
  JsObject* j = reinterpret_cast<JsObject*>(o);
  if (j->jsId > 0) java::JsRelease(j->instanceId, j->jsId);
  free(j);
}

void js_invalidate(NPObject*) {}

bool js_hasMethod(NPObject* o, NPIdentifier name) {
  Instance* inst = InstanceOf(o);
  if (!inst) return false;
  std::string e = "__fb.hasMethod(" + std::to_string(IdOf(o)) + ",";
  AppendIdent(e, name);
  e += ")";
  return RunBool(inst, e);
}

bool js_invoke(NPObject* o, NPIdentifier name, const NPVariant* args, uint32_t n, NPVariant* r) {
  Instance* inst = InstanceOf(o);
  if (!inst) return false;
  std::string e = "__fb.call(" + std::to_string(IdOf(o)) + ",";
  AppendIdent(e, name);
  e += "," + ArgsLiteral(args, n) + ")";
  return RunJs(inst, e, r);
}

bool js_invokeDefault(NPObject* o, const NPVariant* args, uint32_t n, NPVariant* r) {
  Instance* inst = InstanceOf(o);
  if (!inst) return false;
  return RunJs(inst, "__fb.callDefault(" + std::to_string(IdOf(o)) + "," + ArgsLiteral(args, n) + ")",
               r);
}

bool js_hasProperty(NPObject* o, NPIdentifier name) {
  Instance* inst = InstanceOf(o);
  if (!inst) return false;
  std::string e = "__fb.has(" + std::to_string(IdOf(o)) + ",";
  AppendIdent(e, name);
  e += ")";
  return RunBool(inst, e);
}

bool js_getProperty(NPObject* o, NPIdentifier name, NPVariant* r) {
  Instance* inst = InstanceOf(o);
  if (!inst) return false;
  std::string e = "__fb.get(" + std::to_string(IdOf(o)) + ",";
  AppendIdent(e, name);
  e += ")";
  return RunJs(inst, e, r);
}

bool js_setProperty(NPObject* o, NPIdentifier name, const NPVariant* v) {
  Instance* inst = InstanceOf(o);
  if (!inst) return false;
  std::string e = "__fb.set(" + std::to_string(IdOf(o)) + ",";
  AppendIdent(e, name);
  e += ",";
  AppendJsLiteral(e, *v);
  e += ")";
  return RunBool(inst, e);
}

bool js_removeProperty(NPObject* o, NPIdentifier name) {
  Instance* inst = InstanceOf(o);
  if (!inst) return false;
  std::string e = "__fb.del(" + std::to_string(IdOf(o)) + ",";
  AppendIdent(e, name);
  e += ")";
  return RunBool(inst, e);
}

bool js_enumerate(NPObject* o, NPIdentifier** ids, uint32_t* count) {
  Instance* inst = InstanceOf(o);
  if (!inst) return false;
  NPVariant r;
  VOID_TO_NPVARIANT(r);
  if (!RunJs(inst, "__fb.keys(" + std::to_string(IdOf(o)) + ")", &r) || !NPVARIANT_IS_STRING(r)) {
    npn_releasevariantvalue(&r);
    return false;
  }
  // keys are joined with U+0000
  std::string all(r.value.stringValue.UTF8Characters, r.value.stringValue.UTF8Length);
  npn_releasevariantvalue(&r);
  std::vector<NPIdentifier> out;
  size_t pos = 0;
  while (pos < all.size()) {
    size_t z = all.find('\0', pos);
    std::string k = all.substr(pos, z == std::string::npos ? std::string::npos : z - pos);
    if (!k.empty()) out.push_back(npn_getstringidentifier(k.c_str()));
    if (z == std::string::npos) break;
    pos = z + 1;
  }
  *count = static_cast<uint32_t>(out.size());
  *ids = static_cast<NPIdentifier*>(malloc(sizeof(NPIdentifier) * (out.empty() ? 1 : out.size())));
  for (size_t i = 0; i < out.size(); ++i) (*ids)[i] = out[i];
  return true;
}

bool js_construct(NPObject* o, const NPVariant* args, uint32_t n, NPVariant* r) {
  Instance* inst = InstanceOf(o);
  if (!inst) return false;
  return RunJs(inst, "__fb.construct(" + std::to_string(IdOf(o)) + "," + ArgsLiteral(args, n) + ")",
               r);
}

NPClass g_jsClass = {
    NP_CLASS_STRUCT_VERSION_CTOR,
    js_allocate,
    js_deallocate,
    js_invalidate,
    js_hasMethod,
    js_invoke,
    js_invokeDefault,
    js_hasProperty,
    js_getProperty,
    js_setProperty,
    js_removeProperty,
    js_enumerate,
    js_construct,
};

}  // namespace

void InitRuntimeFuncs(NPNetscapeFuncs* f) {
  f->getstringidentifier = npn_getstringidentifier;
  f->getstringidentifiers = npn_getstringidentifiers;
  f->getintidentifier = npn_getintidentifier;
  f->identifierisstring = npn_identifierisstring;
  f->utf8fromidentifier = npn_utf8fromidentifier;
  f->intfromidentifier = npn_intfromidentifier;
  f->createobject = npn_createobject;
  f->retainobject = npn_retainobject;
  f->releaseobject = npn_releaseobject;
  f->invoke = npn_invoke;
  f->invokeDefault = npn_invokedefault;
  f->evaluate = npn_evaluate;
  f->getproperty = npn_getproperty;
  f->setproperty = npn_setproperty;
  f->removeproperty = npn_removeproperty;
  f->hasproperty = npn_hasproperty;
  f->hasmethod = npn_hasmethod;
  f->releasevariantvalue = npn_releasevariantvalue;
  f->setexception = npn_setexception;
  f->enumerate = npn_enumerate;
  f->construct = npn_construct;
}

JsObject* NewJsObject(Instance* inst, int jsId) {
  auto* o = reinterpret_cast<JsObject*>(npn_createobject(&inst->npp, &g_jsClass));
  o->instanceId = inst->id;
  o->jsId = jsId;
  return o;
}

bool IsJsObject(NPObject* o) { return o && o->_class == &g_jsClass; }
int JsObjectId(NPObject* o) { return reinterpret_cast<JsObject*>(o)->jsId; }

void AppendJsString(std::string& out, const char* s, size_t len) {
  out += '"';
  for (size_t i = 0; i < len; ++i) {
    unsigned char c = static_cast<unsigned char>(s[i]);
    switch (c) {
      case '"': out += "\\\""; break;
      case '\\': out += "\\\\"; break;
      case '\n': out += "\\n"; break;
      case '\r': out += "\\r"; break;
      case '\t': out += "\\t"; break;
      default:
        if (c < 0x20) {
          char buf[8];
          snprintf(buf, sizeof(buf), "\\u%04x", c);
          out += buf;
        } else if (c == 0xE2 && i + 2 < len && static_cast<unsigned char>(s[i + 1]) == 0x80 &&
                   (static_cast<unsigned char>(s[i + 2]) == 0xA8 ||
                    static_cast<unsigned char>(s[i + 2]) == 0xA9)) {
          // U+2028 / U+2029 are line terminators inside JS string literals.
          out += static_cast<unsigned char>(s[i + 2]) == 0xA8 ? "\\u2028" : "\\u2029";
          i += 2;
        } else {
          out += static_cast<char>(c);
        }
    }
  }
  out += '"';
}

void AppendJsLiteral(std::string& out, const NPVariant& v) {
  switch (v.type) {
    case NPVariantType_Void: out += "undefined"; break;
    case NPVariantType_Null: out += "null"; break;
    case NPVariantType_Bool: out += v.value.boolValue ? "true" : "false"; break;
    case NPVariantType_Int32: out += std::to_string(v.value.intValue); break;
    case NPVariantType_Double: {
      double d = v.value.doubleValue;
      if (isnan(d)) out += "NaN";
      else if (isinf(d)) out += d > 0 ? "Infinity" : "-Infinity";
      else {
        char buf[40];
        snprintf(buf, sizeof(buf), "%.17g", d);
        out += buf;
      }
      break;
    }
    case NPVariantType_String:
      AppendJsString(out, v.value.stringValue.UTF8Characters, v.value.stringValue.UTF8Length);
      break;
    case NPVariantType_Object:
      if (IsJsObject(v.value.objectValue)) {
        out += "__fb.o(" + std::to_string(JsObjectId(v.value.objectValue)) + ")";
      } else {
        // Plugin-side objects cannot be handed to JS yet.
        LOGW("passing a plugin NPObject to JavaScript is not supported (sent null)");
        out += "null";
      }
      break;
  }
}

bool RunJs(Instance* inst, const std::string& expr, NPVariant* result) {
  VOID_TO_NPVARIANT(*result);
  java::JsResult r;
  if (!java::JsEval(inst->id, expr, &r)) return false;
  switch (r.type) {
    case kJsUndefined: VOID_TO_NPVARIANT(*result); return true;
    case kJsNull: NULL_TO_NPVARIANT(*result); return true;
    case kJsBool: BOOLEAN_TO_NPVARIANT(r.b, *result); return true;
    case kJsInt: INT32_TO_NPVARIANT(r.i, *result); return true;
    case kJsDouble: DOUBLE_TO_NPVARIANT(r.d, *result); return true;
    case kJsString: {
      auto* s = static_cast<NPUTF8*>(malloc(r.s.size() + 1));
      memcpy(s, r.s.data(), r.s.size());
      s[r.s.size()] = 0;
      STRINGN_TO_NPVARIANT(s, static_cast<uint32_t>(r.s.size()), *result);
      return true;
    }
    case kJsObject: {
      JsObject* o = NewJsObject(inst, r.objId);
      OBJECT_TO_NPVARIANT(reinterpret_cast<NPObject*>(o), *result);
      return true;
    }
    case kJsError:
    default:
      LOGD("JS error: %s", r.s.c_str());
      return false;
  }
}

NPIdentifier HostStringIdentifier(const char* name) { return npn_getstringidentifier(name); }
void HostReleaseVariant(NPVariant* v) { npn_releasevariantvalue(v); }

void ReleaseInstanceObjects(Instance* inst) {
  if (inst->windowObject) npn_releaseobject(reinterpret_cast<NPObject*>(inst->windowObject));
  if (inst->elementObject) npn_releaseobject(reinterpret_cast<NPObject*>(inst->elementObject));
  if (inst->scriptable) npn_releaseobject(inst->scriptable);
  inst->windowObject = nullptr;
  inst->elementObject = nullptr;
  inst->scriptable = nullptr;
}

}  // namespace fh
