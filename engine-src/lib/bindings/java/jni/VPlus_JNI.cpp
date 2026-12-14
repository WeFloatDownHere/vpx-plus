// license:GPLv3+
// VPX Plus native additions: DMD frames for the app's own movable DMD, pause, and live point of view changes.

#include "core/stdafx.h"
#include <dlfcn.h>
#include "physics/cabinet/NudgeHandler.h"
#include <atomic>
#include "core/extern.h"
#include "parts/pintable.h"
#include "parts/ball.h"
#include "core/player.h"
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
static std::atomic<bool> preferMono { false };

// Prefer the largest colour display (colourised ROMs), else the largest monochrome one. Skip video monitors.
static void SelectSource(std::vector<DisplaySrcId>& items)
{
   DisplaySrcId best = {};
   bool found = false;
   auto ok = [](const DisplaySrcId& s) {
      return (s.hardware & CTLPI_DISPLAY_HARDWARE_FAMILY_MASK) != CTLPI_DISPLAY_HARDWARE_CRT_DISPLAY && s.width * s.height <= 512u * 128u;
   };
   if (preferMono)
      for (const DisplaySrcId& s : items)
         if (s.frameFormat == CTLPI_DISPLAY_FORMAT_LUM32F && ok(s) && s.width > best.width) { best = s; found = true; }
   if (!found)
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
int g_vplusRumblePad = -1;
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

// Reads the running machine's CPU memory (the score and game-over locations of the high score maps). Uses
// libpinmame directly; returns null when no ROM is running.
typedef int (*PinmameReadMemFn)(uint32_t address, uint8_t* const p_buffer, int size);
typedef int (*PinmameIsRunningFn)();
JNIEXPORT jbyteArray JNICALL Java_org_vpinball_app_jni_VPlusJNI_ReadCpu(JNIEnv* env, jclass, jint address, jint size)
{
   static PinmameReadMemFn readMem = nullptr;
   static PinmameIsRunningFn isRunning = nullptr;
   static bool looked = false;
   if (!looked)
   {
      looked = true;
      void* h = dlopen("libpinmame.so", RTLD_NOW | RTLD_NOLOAD);
      if (!h) h = dlopen("libpinmame.so", RTLD_NOW);
      if (h)
      {
         readMem = (PinmameReadMemFn)dlsym(h, "PinmameReadMainCPUMemory");
         isRunning = (PinmameIsRunningFn)dlsym(h, "PinmameIsRunning");
      }
   }
   if (!readMem || size <= 0 || size > 4096 || (isRunning && !isRunning()))
      return nullptr;
   std::vector<uint8_t> buf(size);
   if (readMem((uint32_t)address, buf.data(), size) < 0)
      return nullptr;
   jbyteArray out = env->NewByteArray(size);
   env->SetByteArrayRegion(out, 0, size, (const jbyte*)buf.data());
   return out;
}

// Prefer the monochrome DMD over a colour-pack one (when the player picked their own colours), and re-select.
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_SetPreferMono(JNIEnv*, jclass, jboolean mono)
{
   VPlus::preferMono = mono;
   SDL_RunOnMainThread([](void*) {
      std::lock_guard lock(VPlus::srcMutex);
      if (VPlus::dmdSource) VPlus::dmdSource->Refresh();
   }, nullptr, false);
}

// True while the engine is still showing its own loading screen (VPX Plus keeps its loading screen up until then).
JNIEXPORT jboolean JNICALL Java_org_vpinball_app_jni_VPlusJNI_IsLoading(JNIEnv*, jclass)
{
   Player* const p = g_pplayer;
   // also until the first frames of play are drawn (textures being prepared on a table's first run come before them)
   return p && (p->m_isLoading || p->m_isStartupLoading || p->m_overall_frames < 5) ? JNI_TRUE : JNI_FALSE;
}

// Lighting and nudge, live. what: 0 brightness (exposure 0..2), 1 tone style (0 Reinhard, 1 AgX, 2 Filmic, 3 Neutral),
// 2 bloom off (0/1), 3 room light (0 table's own, 1 my level, 2 time of day), 4 my light level (0..1), 5 latitude,
// 6 longitude, 7 nudge strength (0..2). The app keeps the values per table and sets them again at each start.
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_SetLight(JNIEnv*, jclass, jint what, jfloat value)
{
   RunOnMain([what, value]() {
      Player* const p = g_pplayer;
      if (!p || !p->m_renderer)
         return;
      Renderer* const r = p->m_renderer.get();
      switch (what)
      {
      case 0: r->m_exposure = value; break;
      case 1: r->m_toneMapper = static_cast<ToneMapper>((int)value); break;
      case 2: r->m_bloomOff = value != 0.f; break;
      case 3: r->m_sceneLighting.SetMode(static_cast<Renderer::SceneLighting::Mode>((int)value)); break;
      case 4: r->m_sceneLighting.SetUserLightLevel(value); break;
      case 5: r->m_sceneLighting.SetLatitude(value); break;
      case 6: r->m_sceneLighting.SetLongitude(value); break;
      case 7:
         // touch (and keys) nudge strength
         if (p->m_pininput.m_nudgeHandler)
            p->m_pininput.m_nudgeHandler->SetKeyboardNudgeStrength(value);
         return;
      case 8:
         // controller stick nudge strength (one bump per flick)
         if (p->m_pininput.m_nudgeHandler)
         {
            auto* nh = p->m_pininput.m_nudgeHandler.get();
            for (int i = 0; i < nh->GetSensorCount(); i++)
               if (nh->GetSensor(i))
                  nh->GetSensor(i)->SetStrengthScale(value);
         }
         return;
      default: return;
      }
      if (s_staticPrepassOff.exchange(1) == 0)
         r->DisableStaticPrePass(true); // re-enabled by EndViewEdit when the player lets go
      r->MarkShaderDirty();
      if (p->m_ptable) p->m_ptable->FireOptionEvent(PinTable::OptionEventType::Changed);
   });
}

// The current values of SetLight's 8 settings. False when no table is running.
JNIEXPORT jboolean JNICALL Java_org_vpinball_app_jni_VPlusJNI_GetLight(JNIEnv* env, jclass, jfloatArray out)
{
   jfloat v[9] = {};
   bool ok = false;
   RunOnMain([&v, &ok]() {
      Player* const p = g_pplayer;
      if (!p || !p->m_renderer)
         return;
      Renderer* const r = p->m_renderer.get();
      v[0] = r->m_exposure;
      v[1] = (float)(int)r->m_toneMapper;
      v[2] = r->m_bloomOff ? 1.f : 0.f;
      v[3] = (float)(int)r->m_sceneLighting.GetMode();
      v[4] = r->m_sceneLighting.GetUserLightLevel();
      v[5] = r->m_sceneLighting.GetLatitude();
      v[6] = r->m_sceneLighting.GetLongitude();
      v[7] = p->m_pininput.m_nudgeHandler ? p->m_pininput.m_nudgeHandler->GetKeyboardNudgeStrength() : 1.f;
      v[8] = 1.f;
      if (auto* nh = p->m_pininput.m_nudgeHandler.get())
         for (int i = 0; i < nh->GetSensorCount(); i++)
            if (nh->GetSensor(i)) { v[8] = nh->GetSensor(i)->GetStrengthScale(); break; }
      ok = true;
   });
   if (ok)
      env->SetFloatArrayRegion(out, 0, min(9, (int)env->GetArrayLength(out)), v);
   return ok ? JNI_TRUE : JNI_FALSE;
}

// First use of a ROM: runs it on its own (no table, no input) for a few seconds so the machine initialises its memory
// and PinMAME writes a valid .nv when it stops. Then the app adjusts that file (volume, Free Play). path ends in '/'.
// Returns 0 when done, a negative value when libpinmame isn't there or the ROM didn't start.
struct VPlusPinmameConfig
{
   int audioFormat;
   int sampleRate;
   char vpmPath[512];
   void* callbacks[12];
};
typedef void (*PmSetConfigFn)(const VPlusPinmameConfig*);
typedef int (*PmRunFn)(const char*);
typedef int (*PmIntFn)();
typedef void (*PmVoidFn)();
typedef void (*PmSetIntFn)(int);
JNIEXPORT jint JNICALL Java_org_vpinball_app_jni_VPlusJNI_PrepareMachine(JNIEnv* env, jclass, jstring jrom, jstring jpath, jint runMs)
{
   void* h = dlopen("libpinmame.so", RTLD_NOW | RTLD_NOLOAD);
   if (!h) h = dlopen("libpinmame.so", RTLD_NOW);
   if (!h) return -1;
   auto setConfig = (PmSetConfigFn)dlsym(h, "PinmameSetConfig");
   auto run = (PmRunFn)dlsym(h, "PinmameRun");
   auto isRunning = (PmIntFn)dlsym(h, "PinmameIsRunning");
   auto stop = (PmVoidFn)dlsym(h, "PinmameStop");
   auto handleKeyboard = (PmSetIntFn)dlsym(h, "PinmameSetHandleKeyboard");
   if (!setConfig || !run || !isRunning || !stop) return -2;
   if (isRunning()) return -3; // a table is running: never touch it
   const char* rom = env->GetStringUTFChars(jrom, nullptr);
   const char* path = env->GetStringUTFChars(jpath, nullptr);
   static VPlusPinmameConfig cfg;
   memset(&cfg, 0, sizeof(cfg));
   cfg.audioFormat = 0;
   cfg.sampleRate = 48000;
   strncpy(cfg.vpmPath, path, sizeof(cfg.vpmPath) - 1);
   setConfig(&cfg);
   if (handleKeyboard) handleKeyboard(0);
   const int status = run(rom);
   PLOGI << "VPX Plus machine setup: " << rom << " start status " << status;
   env->ReleaseStringUTFChars(jrom, rom);
   env->ReleaseStringUTFChars(jpath, path);
   if (status != 0) return -10 - status;
   for (int i = 0; i < 60 && !isRunning(); i++) SDL_Delay(50);
   if (!isRunning()) return -4;
   // Williams WPC machines start a fresh memory with "FACTORY SETTINGS RESTORED / BOOKKEEPING TOTALS CLEARED" and wait
   // there for the operator. Out of sight, press the coin door Escape (Cancel) button a few times once it has booted, as
   // an operator would; in attract mode that button does nothing. Other systems are left to boot on their own.
   typedef uint64_t (*PmGenFn)();
   typedef void (*PmSetSwitchFn)(int, int);
   auto hwGen = (PmGenFn)dlsym(h, "PinmameGetHardwareGen");
   auto setSwitch = (PmSetSwitchFn)dlsym(h, "PinmameSetSwitch");
   const uint64_t gen = hwGen ? hwGen() : 0;
   const bool wpc = (gen & 0xFFull) != 0; // WPC alphanumeric, DMD, Fliptronics, DCS, Security, WPC-95
   PLOGI << "VPX Plus machine setup: hardware " << gen << (wpc ? " (WPC)" : "");
   if (wpc && setSwitch)
   {
      SDL_Delay(runMs / 2);
      for (int i = 0; i < 4; i++)
      {
         setSwitch(5, 1); // WPC coin door Escape
         SDL_Delay(150);
         setSwitch(5, 0);
         SDL_Delay(1100);
      }
      SDL_Delay(2500); // let it settle in attract mode and save its memory
   }
   else
      SDL_Delay(runMs);
   stop();
   for (int i = 0; i < 100 && isRunning(); i++) SDL_Delay(50);
   PLOGI << "VPX Plus machine setup done";
   return 0;
}

// Leaves the operator menus at once: restarts the running ROM (like the machine's own reset), which keeps every
// setting already saved in its memory and boots straight back into attract mode. Returns false if no ROM runs.
JNIEXPORT jboolean JNICALL Java_org_vpinball_app_jni_VPlusJNI_ResetMachine(JNIEnv*, jclass)
{
   void* h = dlopen("libpinmame.so", RTLD_NOW | RTLD_NOLOAD);
   if (!h) return JNI_FALSE;
   typedef int (*PmResetFn)();
   auto reset = (PmResetFn)dlsym(h, "PinmameReset");
   auto isRunning = (PmIntFn)dlsym(h, "PinmameIsRunning");
   if (!reset || !isRunning || !isRunning()) return JNI_FALSE;
   const int st = reset();
   PLOGI << "VPX Plus: machine reset " << st;
   return st == 0 ? JNI_TRUE : JNI_FALSE;
}

// Rumble only on the n-th connected controller (whose turn it is), or -1 for all of them.
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_SetRumblePad(JNIEnv*, jclass, jint index)
{
   g_vplusRumblePad = index;
}

// Game sound volume, 0..100. which: 0 backglass (ROM / music), 1 playfield (mechanical sounds). Applied live and saved.
JNIEXPORT jint JNICALL Java_org_vpinball_app_jni_VPlusJNI_GetVolume(JNIEnv*, jclass, jint which)
{
   int v = -1;
   RunOnMain([&v, which]() {
      if (g_pplayer)
         v = (int)lroundf(100.f * (which == 0 ? g_pplayer->m_backglassVolume : g_pplayer->m_playfieldVolume));
   });
   return v;
}

JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_SetVolume(JNIEnv*, jclass, jint which, jint value)
{
   RunOnMain([which, value]() {
      const int v = value < 0 ? 0 : value > 100 ? 100 : (int)value;
      Settings& settings = g_settingsService.GetAppSettings();
      if (which == 0) settings.SetPlayer_MusicVolume(v, false);
      else settings.SetPlayer_SoundVolume(v, false);
      settings.Save();
      if (g_pplayer)
      {
         if (which == 0) g_pplayer->m_backglassVolume = (float)v / 100.f;
         else g_pplayer->m_playfieldVolume = (float)v / 100.f;
         g_pplayer->UpdateVolume();
      }
   });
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

// After the screen changed size (folding / unfolding, split screen): makes sure the engine reads the new window size
// and lays the table out again for the new shape. surfaceW/H are the size Android gave the game's view, for the log.
JNIEXPORT void JNICALL Java_org_vpinball_app_jni_VPlusJNI_Resync(JNIEnv*, jclass, jint surfaceW, jint surfaceH)
{
   SDL_RunOnMainThread([](void* ud) {
      int* sz = static_cast<int*>(ud);
      if (g_pplayer && g_pplayer->m_playfieldWnd)
      {
         g_pplayer->m_playfieldWnd->OnResized();
         PLOGI << "VPX Plus resize: view " << sz[0] << 'x' << sz[1] << ", window " << g_pplayer->m_playfieldWnd->GetWidth() << 'x' << g_pplayer->m_playfieldWnd->GetHeight()
               << " (" << g_pplayer->m_playfieldWnd->GetPixelWidth() << 'x' << g_pplayer->m_playfieldWnd->GetPixelHeight() << " px)";
         if (g_pplayer->m_renderer)
         {
            g_pplayer->m_renderer->InvalidateLayout();
            g_pplayer->m_renderer->DisableStaticPrePass(true);
            g_pplayer->m_renderer->DisableStaticPrePass(false); // redo the static pre-render at the new size
         }
      }
      delete[] sz;
   }, new int[2] { surfaceW, surfaceH }, false);
}

// The engine's own starting point of view for the Camera mode on this screen shape (landscape or portrait), as
// the 13 fields of GetView. Returns false when no table is running.
JNIEXPORT jboolean JNICALL Java_org_vpinball_app_jni_VPlusJNI_GetDefaultCamera(JNIEnv* env, jclass, jfloatArray out)
{
   if (!g_pplayer || !g_pplayer->m_ptable || !g_pplayer->m_playfieldWnd)
      return JNI_FALSE;
   const Settings& s = g_settingsService.GetAppSettings();
   const bool portrait = g_pplayer->m_playfieldWnd->GetWidth() < g_pplayer->m_playfieldWnd->GetHeight();
   const ViewSetup& cur = g_pplayer->m_ptable->GetViewSetup();
   jfloat v[13];
   v[0] = 1.f; // camera
   v[1] = portrait ? s.GetDefaultCamera_FSSLookAt() : s.GetDefaultCamera_DesktopLookAt();
   v[2] = portrait ? s.GetDefaultCamera_FSSFov() : s.GetDefaultCamera_DesktopFov();
   v[3] = 0.f;
   v[4] = portrait ? s.GetDefaultCamera_FSSScaleX() : s.GetDefaultCamera_DesktopScaleX();
   v[5] = portrait ? s.GetDefaultCamera_FSSScaleY() : s.GetDefaultCamera_DesktopScaleY();
   v[6] = portrait ? s.GetDefaultCamera_FSSScaleZ() : s.GetDefaultCamera_DesktopScaleZ();
   v[7] = CMTOVPU(portrait ? s.GetDefaultCamera_FSSCamX() : s.GetDefaultCamera_DesktopCamX());
   v[8] = CMTOVPU(portrait ? s.GetDefaultCamera_FSSCamY() : s.GetDefaultCamera_DesktopCamY());
   v[9] = CMTOVPU(portrait ? s.GetDefaultCamera_FSSCamZ() : s.GetDefaultCamera_DesktopCamZ());
   v[10] = 0.f;
   v[11] = portrait ? s.GetDefaultCamera_FSSViewVOfs() : s.GetDefaultCamera_DesktopViewVOfs();
   v[12] = cur.mViewportRotation;
   env->SetFloatArrayRegion(out, 0, 13, v);
   return JNI_TRUE;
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
// Ball cam: the ball nearest the flippers (largest y on the playfield). out: x, y, z, table bottom, table right.
// Returns the number of balls in play (0 = none, out untouched).
JNIEXPORT jint JNICALL Java_org_vpinball_app_jni_VPlusJNI_GetBall(JNIEnv* env, jclass, jfloatArray out)
{
   jfloat v[5] = { 0.f, 0.f, 0.f, 0.f, 0.f };
   int n = 0;
   RunOnMain([&v, &n]() {
      if (!g_pplayer || !g_pplayer->m_ptable)
         return;
      const float bottom = g_pplayer->m_ptable->m_bottom, right = g_pplayer->m_ptable->m_right;
      for (Ball* b : g_pplayer->m_vball)
      {
         if (b == nullptr)
            continue;
         const vec3& p = b->GetPosition();
         if (p.y < 0.f || p.y > bottom || p.x < 0.f || p.x > right)
            continue;
         if (n == 0 || p.y > v[1]) { v[0] = p.x; v[1] = p.y; v[2] = p.z; }
         n++;
      }
      v[3] = bottom; v[4] = right;
   });
   if (n > 0)
      env->SetFloatArrayRegion(out, 0, 5, v);
   return n;
}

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
