// license:GPLv3+
// VPX Plus native additions: DMD frames for the app's own movable DMD, pause, and live point of view changes.

#include "core/stdafx.h"
#include "core/extern.h"
#include "parts/pintable.h"
#include "renderer/Renderer.h"

#include "plugins/MsgPluginManager.h"
#include "plugins/ControllerPlugin.h"
#include "plugins/ColorSpace.h"

#include <SDL3/SDL_init.h>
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

extern "C" {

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
