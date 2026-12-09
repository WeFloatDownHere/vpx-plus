// license:GPLv3+
// VPX Plus native additions: DMD frames for the app's own movable DMD, pause, and live point of view changes.

#include "core/stdafx.h"
#include "core/extern.h"
#include "parts/pintable.h"
#include "renderer/Renderer.h"
#include "ui/live/LiveUI.h"

#include "plugins/MsgPluginManager.h"
#include "plugins/ControllerPlugin.h"
#include "plugins/ColorSpace.h"

#include "core/SettingsService.h"
#include "input/InputManager.h"
#include "input/InputAction.h"

#include <SDL3/SDL_init.h>
#include <SDL3/SDL_system.h>
#include <jni.h>
#include <atomic>
#include <mutex>

using namespace PinballPlugin::Controller;

namespace VPlus {

static const MsgPluginAPI* msgApi = nullptr;
static uint32_t endpointId = 0;
static std::mutex srcMutex;
static std::unique_ptr<CtrlItemConsumer<DisplaySrcId>> dmdSource;
static unsigned int lastFrameId = 0xFFFFFFFFu;

// Prefer the largest colour display (colourised ROMs), else the largest monochrome one. Skip video monitors.
static void SelectSource(std::vector<DisplaySrcId>& items)
{
   DisplaySrcId best = {};
   bool found = false;
   auto ok = [](const DisplaySrcId& s) {
      return (s.hardware & CTLPI_DISPLAY_HARDWARE_FAMILY_MASK) != CTLPI_DISPLAY_HARDWARE_CRT_DISPLAY && s.width * s.height <= 512u * 128u;
   };
   for (const DisplaySrcId& s : items)
      if (s.frameFormat != CTLPI_DISPLAY_FORMAT_LUM32F && ok(s) && s.width > best.width) { best = s; found = true; }
   if (!found)
      for (const DisplaySrcId& s : items)
         if (s.frameFormat == CTLPI_DISPLAY_FORMAT_LUM32F && ok(s) && s.width > best.width) { best = s; found = true; }
   items.clear();
   if (found)
      items.push_back(best);
}

}

using namespace VPlus;

MSGPI_EXPORT void MSGPIAPI VPlusDMDPluginLoad(const uint32_t sessionId, const MsgPluginAPI* api)
{
   std::lock_guard lock(srcMutex);
   if (dmdSource)
      return;
   msgApi = api;
   endpointId = sessionId;
   dmdSource = std::make_unique<CtrlItemConsumer<DisplaySrcId>>(api, sessionId, CTLPI_DISPLAY_GET_SRC_MSG, CTLPI_DISPLAY_ON_SRC_CHG_MSG,
      [](std::vector<DisplaySrcId>& items) { SelectSource(items); }, []() {}, []() { lastFrameId = 0xFFFFFFFFu; });
   dmdSource->Subscribe();
}

MSGPI_EXPORT void MSGPIAPI VPlusDMDPluginUnload()
{
   std::lock_guard lock(srcMutex);
   if (!dmdSource)
      return;
   dmdSource->Unsubscribe();
   dmdSource = nullptr;
   msgApi = nullptr;
}

// Called from VPinballLib::SetupStaticPlugins
void VPlusRegisterPlugins(MsgPI::MsgPluginManager& manager)
{
   auto plugin = manager.RegisterPlugin("VPlusDMD", "VPlusDMD", "VPX Plus movable DMD", "VPX Plus", "1.0", "", &VPlusDMDPluginLoad, &VPlusDMDPluginUnload);
   if (plugin)
      manager.LoadPlugin(*plugin);
}

static std::atomic<int> s_staticPrepassOff { 0 };

// ------------------------------------------------------------------------------------------------
// Engine -> app notifications (menu requests, new controllers, touch hint)

bool g_vplusTriggerFlippers = false;
bool g_vplusHideTableDMD = false;
extern bool (*g_vplusOpenMenuHook)(const string& page);
extern void (*g_vplusControllerHook)(const string& deviceName);
extern void (*g_vplusTouchHintHook)();

static jclass s_vplusClass = nullptr;
static jmethodID s_onEngine = nullptr;

static void NotifyApp(const char* what, const string& arg)
{
   if (!s_vplusClass || !s_onEngine)
      return;
   JNIEnv* env = (JNIEnv*)SDL_GetAndroidJNIEnv();
   if (!env)
      return;
   jstring jw = env->NewStringUTF(what);
   jstring ja = env->NewStringUTF(arg.c_str());
   env->CallStaticVoidMethod(s_vplusClass, s_onEngine, jw, ja);
   env->DeleteLocalRef(jw);
   env->DeleteLocalRef(ja);
   if (env->ExceptionCheck())
      env->ExceptionClear();
}

static bool OnOpenMenu(const string& page) { NotifyApp("menu", page); return true; }
static void OnController(const string& name) { NotifyApp("controller", name); }
static void OnTouchHint() { NotifyApp("touchhint", ""s); }

template <typename F> static void RunOnMain(F&& f)
{
   auto* fn = new std::function<void()>(std::forward<F>(f));
   SDL_RunOnMainThread([](void* ud) {
      auto* p = static_cast<std::function<void()>*>(ud);
      (*p)();
      delete p;
   }, fn, true);
}

// Default keys for one action, plus the default controller buttons for it on every connected controller
static void ResetOne(InputManager& im, unsigned int index)
{
   const auto& actions = im.GetInputActions();
   actions[index]->SetMapping(actions[index]->GetDefaultMappingString());
   for (uint16_t id : im.GetAllDevices())
      if (im.GetDeviceType(id) == InputManager::DeviceType::Joystick && im.IsDeviceConnected(id) && im.HasDeviceDefaultMapping(id))
         im.ApplyDefaultDeviceMappingForAction(id, index);
}

static bool IsVR(const string& label)
{
   return label.rfind("VR ", 0) == 0 || label.find("VR View") != string::npos;
}

extern "C" {

JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_Install(JNIEnv* env, jclass cls)
{
   if (!s_vplusClass)
   {
      s_vplusClass = (jclass)env->NewGlobalRef(cls);
      s_onEngine = env->GetStaticMethodID(cls, "onEngine", "(Ljava/lang/String;Ljava/lang/String;)V");
   }
   g_vplusOpenMenuHook = &OnOpenMenu;
   g_vplusControllerHook = &OnController;
   g_vplusTouchHintHook = &OnTouchHint;
}

JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_SetHideTableDmd(JNIEnv*, jclass, jboolean hide) { g_vplusHideTableDMD = hide; }

// Flippers on triggers (true) or shoulder buttons (false); re-applies the default layout to connected controllers
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_SetControllerLayout(JNIEnv*, jclass, jboolean triggers, jboolean apply)
{
   g_vplusTriggerFlippers = triggers;
   if (!apply)
      return;
   RunOnMain([]() {
      if (!g_pplayer)
         return;
      InputManager& im = g_pplayer->m_pininput;
      for (uint16_t id : im.GetAllDevices())
         if (im.GetDeviceType(id) == InputManager::DeviceType::Joystick && im.IsDeviceConnected(id) && im.HasDeviceDefaultMapping(id))
            im.ApplyDefaultDeviceMapping(id);
   });
}

// Connected controllers as "name" entries
JNIEXPORT jobjectArray JNICALL Java_org_vpinball_app_jni_VPlusJNI_Controllers(JNIEnv* env, jclass)
{
   vector<string> names;
   RunOnMain([&names]() {
      if (!g_pplayer)
         return;
      InputManager& im = g_pplayer->m_pininput;
      for (uint16_t id : im.GetAllDevices())
         if (im.GetDeviceType(id) == InputManager::DeviceType::Joystick && im.IsDeviceConnected(id))
            names.push_back(im.GetDeviceName(id));
   });
   jobjectArray arr = env->NewObjectArray((jsize)names.size(), env->FindClass("java/lang/String"), nullptr);
   for (size_t i = 0; i < names.size(); i++)
   {
      jstring s = env->NewStringUTF(names[i].c_str());
      env->SetObjectArrayElement(arr, (jsize)i, s);
      env->DeleteLocalRef(s);
   }
   return arr;
}

// Input actions as "index|label|current buttons" (VR-only actions left out)
JNIEXPORT jobjectArray JNICALL Java_org_vpinball_app_jni_VPlusJNI_ListActions(JNIEnv* env, jclass)
{
   vector<string> rows;
   RunOnMain([&rows]() {
      if (!g_pplayer)
         return;
      const auto& actions = g_pplayer->m_pininput.GetInputActions();
      for (size_t i = 0; i < actions.size(); i++)
      {
         const string& label = actions[i]->GetLabel();
         if (label.empty() || IsVR(label))
            continue;
         rows.push_back(std::to_string(i) + '|' + label + '|' + actions[i]->GetMappingLabel());
      }
   });
   jobjectArray arr = env->NewObjectArray((jsize)rows.size(), env->FindClass("java/lang/String"), nullptr);
   for (size_t i = 0; i < rows.size(); i++)
   {
      jstring s = env->NewStringUTF(rows[i].c_str());
      env->SetObjectArrayElement(arr, (jsize)i, s);
      env->DeleteLocalRef(s);
   }
   return arr;
}

JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_StartCapture(JNIEnv*, jclass)
{
   RunOnMain([]() { if (g_pplayer) g_pplayer->m_pininput.StartButtonCapture(); });
}

// 1 when a button (or chord) has been captured
JNIEXPORT jint JNICALL Java_org_vpinball_app_jni_VPlusJNI_PollCapture(JNIEnv*, jclass)
{
   int r = 0;
   RunOnMain([&r]() { r = g_pplayer && g_pplayer->m_pininput.IsButtonCaptureDone() ? 1 : 0; });
   return r;
}

JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_CancelCapture(JNIEnv*, jclass)
{
   RunOnMain([]() { if (g_pplayer) g_pplayer->m_pininput.EndButtonCapture(); });
}

// Assigns the captured buttons to an action (replacing its mapping, or adding to it)
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_AssignCapture(JNIEnv*, jclass, jint index, jboolean add)
{
   RunOnMain([index, add]() {
      if (!g_pplayer)
         return;
      InputManager& im = g_pplayer->m_pininput;
      const auto& actions = im.GetInputActions();
      if (index >= 0 && (size_t)index < actions.size() && im.IsButtonCaptureDone())
      {
         if (!add)
            actions[index]->ClearMapping();
         actions[index]->AddMapping(im.GetButtonCapture()); // ButtonMapping can't be copied: pass the capture as is
         Settings& settings = g_settingsService.GetAppSettings();
         actions[index]->SaveMapping(settings);
         settings.Save();
      }
      im.EndButtonCapture();
   });
}

// mode 0: clear, 1: back to default
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_ResetAction(JNIEnv*, jclass, jint index, jint mode)
{
   RunOnMain([index, mode]() {
      if (!g_pplayer)
         return;
      const auto& actions = g_pplayer->m_pininput.GetInputActions();
      if (index < 0 || (size_t)index >= actions.size())
         return;
      if (mode == 0)
         actions[index]->ClearMapping();
      else
         ResetOne(g_pplayer->m_pininput, (unsigned int)index);
      Settings& settings = g_settingsService.GetAppSettings();
      actions[index]->SaveMapping(settings);
      settings.Save();
   });
}

// Every action back to its default keys and, for connected controllers, their default buttons
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_ResetAllActions(JNIEnv*, jclass)
{
   RunOnMain([]() {
      if (!g_pplayer)
         return;
      InputManager& im = g_pplayer->m_pininput;
      const auto& actions = im.GetInputActions();
      for (size_t i = 0; i < actions.size(); i++)
         actions[i]->SetMapping(actions[i]->GetDefaultMappingString());
      for (uint16_t id : im.GetAllDevices())
         if (im.GetDeviceType(id) == InputManager::DeviceType::Joystick && im.IsDeviceConnected(id) && im.HasDeviceDefaultMapping(id))
            im.ApplyDefaultDeviceMapping(id);
      Settings& settings = g_settingsService.GetAppSettings();
      for (size_t i = 0; i < actions.size(); i++)
         actions[i]->SaveMapping(settings);
      settings.Save();
   });
}

// True while the engine shows one of its own screens (loading/preparing progress)
JNIEXPORT jboolean JNICALL Java_org_vpinball_app_jni_VPlusJNI_EngineUiOpen(JNIEnv*, jclass)
{
   return (g_pplayer && g_pplayer->m_liveUI && g_pplayer->m_liveUI->IsInGameUIOpened()) ? JNI_TRUE : JNI_FALSE;
}

// Shows the touch areas always (saved), or not
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_SetTouchOverlay(JNIEnv*, jclass, jboolean show)
{
   RunOnMain([show]() {
      g_settingsService.GetAppSettings().SetPlayer_TouchOverlay(show, false);
      g_settingsService.GetAppSettings().Save();
      if (g_pplayer && g_pplayer->m_liveUI)
         g_pplayer->m_liveUI->ShowTouchOverlay(show);
   });
}

// Highlights the touch areas for a while
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_FlashTouchAreas(JNIEnv*, jclass, jint ms)
{
   RunOnMain([ms]() {
      if (g_pplayer && g_pplayer->m_liveUI)
         g_pplayer->m_liveUI->ShowTouchOverlayHint((uint64_t)ms);
   });
}

// Copies the current DMD frame.
// info: [0] width, [1] height, [2] format (0 = luminance 0..255, 1 = ARGB colour), [3] frame id.
// Returns 1 for a new frame, 0 when unchanged, -1 when there is no DMD.
JNIEXPORT jint JNICALL Java_org_vpinball_app_jni_VPlusJNI_GetDmdFrame(JNIEnv* env, jclass, jintArray out, jintArray info)
{
   std::lock_guard lock(srcMutex);
   if (!dmdSource)
      return -1;
   jint result = -1;
   const jsize cap = env->GetArrayLength(out);
   dmdSource->With([&](const std::vector<DisplaySrcId>& items) {
      if (items.empty())
         return;
      const DisplaySrcId& src = items.front();
      const unsigned int n = src.width * src.height;
      if (n == 0 || (jsize)n > cap)
         return;
      const DisplayFrame frame = src.GetRenderFrame(src.callContext);
      if (frame.frame == nullptr)
         return;
      jint inf[4] = { (jint)src.width, (jint)src.height, src.frameFormat == CTLPI_DISPLAY_FORMAT_LUM32F ? 0 : 1, (jint)frame.frameId };
      env->SetIntArrayRegion(info, 0, 4, inf);
      if (frame.frameId == lastFrameId)
      {
         result = 0;
         return;
      }
      lastFrameId = frame.frameId;
      jint* dst = env->GetIntArrayElements(out, nullptr);
      switch (src.frameFormat)
      {
      case CTLPI_DISPLAY_FORMAT_LUM32F:
      {
         const float* lum = static_cast<const float*>(frame.frame);
         for (unsigned int i = 0; i < n; ++i)
            dst[i] = (jint)VPXColorSpace::LinearToSRGB(lum[i]);
         break;
      }
      case CTLPI_DISPLAY_FORMAT_SRGB888:
      {
         const uint8_t* p = static_cast<const uint8_t*>(frame.frame);
         for (unsigned int i = 0; i < n; ++i, p += 3)
            dst[i] = (jint)(0xFF000000u | ((uint32_t)p[0] << 16) | ((uint32_t)p[1] << 8) | p[2]);
         break;
      }
      case CTLPI_DISPLAY_FORMAT_SRGB565:
      {
         const uint16_t* p = static_cast<const uint16_t*>(frame.frame);
         for (unsigned int i = 0; i < n; ++i)
         {
            const uint32_t v = p[i];
            const uint32_t r = ((v >> 11) & 0x1F) * 255 / 31, g = ((v >> 5) & 0x3F) * 255 / 63, b = (v & 0x1F) * 255 / 31;
            dst[i] = (jint)(0xFF000000u | (r << 16) | (g << 8) | b);
         }
         break;
      }
      default: break;
      }
      env->ReleaseIntArrayElements(out, dst, 0);
      result = 1;
   });
   return result;
}

JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_SetPaused(JNIEnv*, jclass, jboolean paused)
{
   SDL_RunOnMainThread([](void* ud) {
      if (g_pplayer)
         g_pplayer->SetPlayState(ud == nullptr);
   }, paused ? (void*)1 : nullptr, false);
}

// Point of view, applied live. Fields: 0 mode, 1 look at, 2 FOV, 3 layback, 4 scale X, 5 scale Y, 6 scale Z,
// 7 camera X, 8 camera Y, 9 camera Z, 10 horizontal offset, 11 vertical offset, 12 rotation.
static float* ViewField(ViewSetup& v, int f)
{
   switch (f)
   {
   case 1: return &v.mLookAt; case 2: return &v.mFOV; case 3: return &v.mLayback;
   case 4: return &v.mSceneScaleX; case 5: return &v.mSceneScaleY; case 6: return &v.mSceneScaleZ;
   case 7: return &v.mViewX; case 8: return &v.mViewY; case 9: return &v.mViewZ;
   case 10: return &v.mViewHOfs; case 11: return &v.mViewVOfs; case 12: return &v.mViewportRotation;
   default: return nullptr;
   }
}

struct ViewChange { int field; float value; };

JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_SetView(JNIEnv*, jclass, jint field, jfloat value)
{
   SDL_RunOnMainThread([](void* ud) {
      ViewChange* c = static_cast<ViewChange*>(ud);
      if (g_pplayer && g_pplayer->m_ptable && g_pplayer->m_renderer)
      {
         ViewSetup& v = g_pplayer->m_ptable->GetViewSetup();
         if (c->field == 0)
            v.mMode = (ViewLayoutMode)(int)c->value;
         else if (float* p = ViewField(v, c->field))
            *p = c->value;
         if (s_staticPrepassOff.exchange(1) == 0)
            g_pplayer->m_renderer->DisableStaticPrePass(true);
         g_pplayer->m_renderer->InvalidateLayout();
      }
      delete c;
   }, new ViewChange { field, value }, false);
}

// Re-enables the static pre-render pass once editing is done (better performance).
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_EndViewEdit(JNIEnv*, jclass)
{
   SDL_RunOnMainThread([](void*) {
      if (g_pplayer && g_pplayer->m_renderer && s_staticPrepassOff.exchange(0) == 1)
         g_pplayer->m_renderer->DisableStaticPrePass(false);
   }, nullptr, false);
}

// Reads the current point of view into out[0..12]. Returns false when no table is running.
JNIEXPORT jboolean JNICALL Java_org_vpinball_app_jni_VPlusJNI_GetView(JNIEnv* env, jclass, jfloatArray out)
{
   if (!g_pplayer || !g_pplayer->m_ptable)
      return JNI_FALSE;
   const ViewSetup& v = g_pplayer->m_ptable->GetViewSetup();
   jfloat vals[13];
   vals[0] = (float)(int)v.mMode;
   for (int i = 1; i < 13; ++i)
      vals[i] = *ViewField(const_cast<ViewSetup&>(v), i);
   env->SetFloatArrayRegion(out, 0, 13, vals);
   return JNI_TRUE;
}

}
