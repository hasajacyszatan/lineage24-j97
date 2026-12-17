#define LOG_TAG "j97ahbtest"
#include <android/log.h>
#include <android/hardware_buffer.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <stdio.h>
#include <stdint.h>
#include <string.h>

#ifndef GL_COLOR_RENDERABLE
#define GL_COLOR_RENDERABLE 0x8286
#endif

#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

static const char *egl_strerror(EGLint e) {
  switch (e) {
    case EGL_SUCCESS: return "EGL_SUCCESS";
    case EGL_BAD_PARAMETER: return "EGL_BAD_PARAMETER";
    case EGL_BAD_MATCH: return "EGL_BAD_MATCH";
    case EGL_BAD_ACCESS: return "EGL_BAD_ACCESS";
    case EGL_BAD_ALLOC: return "EGL_BAD_ALLOC";
    case EGL_BAD_ATTRIBUTE: return "EGL_BAD_ATTRIBUTE";
    case EGL_BAD_CONFIG: return "EGL_BAD_CONFIG";
    case EGL_BAD_CONTEXT: return "EGL_BAD_CONTEXT";
    case EGL_BAD_DISPLAY: return "EGL_BAD_DISPLAY";
    case EGL_BAD_SURFACE: return "EGL_BAD_SURFACE";
    case EGL_NOT_INITIALIZED: return "EGL_NOT_INITIALIZED";
    default: return "EGL_OTHER";
  }
}

static EGLDisplay g_dpy;

static int try_size(int w, int h, uint64_t usage, const char *label) {
  AHardwareBuffer_Desc desc = {
      .width = (uint32_t)w,
      .height = (uint32_t)h,
      .layers = 1,
      .format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM,
      .usage = usage,
  };
  AHardwareBuffer *ahb = NULL;
  int err = AHardwareBuffer_allocate(&desc, &ahb);
  LOGI("== %s %dx%d usage=0x%llx allocate=%d ahb=%p", label, w, h,
       (unsigned long long)usage, err, (void *)ahb);
  if (err != 0 || !ahb) return 1;

  AHardwareBuffer_Desc got;
  AHardwareBuffer_describe(ahb, &got);
  LOGI("   desc: %ux%u layers=%u format=%u usage=0x%llx stride=%u",
       got.width, got.height, got.layers, got.format,
       (unsigned long long)got.usage, got.stride);

  PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC pGetNCB =
      (PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC)eglGetProcAddress(
          "eglGetNativeClientBufferANDROID");
  PFNEGLCREATEIMAGEKHRPROC pCreateImage =
      (PFNEGLCREATEIMAGEKHRPROC)eglGetProcAddress("eglCreateImageKHR");
  PFNGLEGLIMAGETARGETTEXTURE2DOESPROC pTargetTexture =
      (PFNGLEGLIMAGETARGETTEXTURE2DOESPROC)eglGetProcAddress(
          "glEGLImageTargetTexture2DOES");

  if (!pGetNCB || !pCreateImage || !pTargetTexture) {
    LOGE("   missing entry points: getNCB=%p createImage=%p targetTex=%p",
         (void *)pGetNCB, (void *)pCreateImage, (void *)pTargetTexture);
    AHardwareBuffer_release(ahb);
    return 1;
  }

  EGLClientBuffer client = pGetNCB(ahb);
  LOGI("   eglGetNativeClientBufferANDROID -> %p (err 0x%x)", (void *)client,
       eglGetError());
  if (!client) {
    AHardwareBuffer_release(ahb);
    return 1;
  }

  EGLint img_attrs[] = {EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE};
  EGLImageKHR img = pCreateImage(g_dpy, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID,
                                 client, img_attrs);
  EGLint e = eglGetError();
  LOGI("   eglCreateImageKHR -> %p (err 0x%x %s)", (void *)img, e,
       egl_strerror(e));
  if (img == EGL_NO_IMAGE_KHR) {
    AHardwareBuffer_release(ahb);
    return 1;
  }

  GLuint tex = 0;
  glGenTextures(1, &tex);
  glBindTexture(GL_TEXTURE_2D, tex);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
  glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
  pTargetTexture(GL_TEXTURE_2D, img);
  GLint glerr = glGetError();
  LOGI("   glEGLImageTargetTexture2DOES -> tex=%u glerr=0x%x", tex, glerr);

  glDeleteTextures(1, &tex);
  AHardwareBuffer_release(ahb);
  return glerr == GL_NO_ERROR ? 0 : 1;
}

int main(void) {
  LOGI("start");
  g_dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
  EGLint major = 0, minor = 0;
  EGLBoolean ok = eglInitialize(g_dpy, &major, &minor);
  LOGI("eglInitialize=%d version=%d.%d err=0x%x", ok, major, minor,
       eglGetError());
  if (!ok) return 1;

  const char *exts = eglQueryString(g_dpy, EGL_EXTENSIONS);
  LOGI("has EGL_ANDROID_get_native_client_buffer: %d",
       exts && strstr(exts, "EGL_ANDROID_get_native_client_buffer") != NULL);

  EGLint cfg_attrs[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                        EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RED_SIZE, 8,
                        EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
                        EGL_NONE};
  EGLConfig cfg = NULL;
  EGLint n = 0;
  eglChooseConfig(g_dpy, cfg_attrs, &cfg, 1, &n);
  EGLint pb_attrs[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
  EGLSurface surf = eglCreatePbufferSurface(g_dpy, cfg, pb_attrs);
  EGLint ctx_attrs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
  EGLContext ctx = eglCreateContext(g_dpy, cfg, EGL_NO_CONTEXT, ctx_attrs);
  ok = eglMakeCurrent(g_dpy, surf, surf, ctx);
  LOGI("makeCurrent=%d err=0x%x", ok, eglGetError());
  LOGI("GL_RENDERER=%s", (const char *)glGetString(GL_RENDERER));

  const uint64_t SAMPLED = AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
  const uint64_t FRAMEBUF = AHARDWAREBUFFER_USAGE_GPU_FRAMEBUFFER;
  const uint64_t COMPOSER = AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY;

  /* Baseline: already known to work. */
  try_size(384, 384, SAMPLED | FRAMEBUF, "baseline_small");
  try_size(1536, 2048, SAMPLED | FRAMEBUF, "baseline_full");

  /* What SurfaceFlinger actually asks gralloc for: HW_COMPOSER -> COMPOSER_OVERLAY,
   * HW_RENDER/HW_FB -> GPU_FRAMEBUFFER, HW_TEXTURE -> GPU_SAMPLED_IMAGE. */
  try_size(1536, 2048, FRAMEBUF | COMPOSER, "composer_fb");
  try_size(1536, 2048, SAMPLED | FRAMEBUF | COMPOSER, "composer_fb_tex");
  try_size(384, 384, FRAMEBUF | COMPOSER, "composer_fb_small");

  /* Skia's GL caps mark a format renderable based on glGetInternalformativ
   * and on FBO completeness. Check RGBA8 the way SkiaGLCaps would. */
  {
    GLint colorRenderable = -1, numSamples = -1, maxSamples = -1;
    PFNGLGETINTERNALFORMATIVPROC pGetInternal =
        (PFNGLGETINTERNALFORMATIVPROC)eglGetProcAddress("glGetInternalformativ");
    if (!pGetInternal) {
      LOGE("no glGetInternalformativ");
    } else {
      pGetInternal(GL_TEXTURE_2D, GL_RGBA8, GL_COLOR_RENDERABLE, 1,
                   &colorRenderable);
      pGetInternal(GL_TEXTURE_2D, GL_RGBA8, GL_NUM_SAMPLE_COUNTS, 1,
                   &numSamples);
    }
    LOGI("RGBA8 internalformat: colorRenderable=%d numSampleCounts=%d err=0x%x",
         colorRenderable, numSamples, glGetError());

    GLuint tex = 0;
    glGenTextures(1, &tex);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 1536, 2048, 0, GL_RGBA,
                 GL_UNSIGNED_BYTE, NULL);
    LOGI("glTexImage2D RGBA8 1536x2048 err=0x%x", glGetError());

    GLuint fbo = 0, rb = 0;
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                           GL_TEXTURE_2D, tex, 0);
    GLenum st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    LOGI("FBO(tex RGBA8) status=0x%x (COMPLETE=0x%x)", st,
         GL_FRAMEBUFFER_COMPLETE);

    glGenRenderbuffers(1, &rb);
    glBindRenderbuffer(GL_RENDERBUFFER, rb);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, 1536, 2048);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0,
                              GL_RENDERBUFFER, rb);
    GLenum st2 = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    LOGI("FBO(rb RGBA8) status=0x%x err=0x%x", st2, glGetError());

    if (pGetInternal)
      pGetInternal(GL_RENDERBUFFER, GL_RGBA8, GL_SAMPLES, 1, &maxSamples);
    LOGI("RGBA8 renderbuffer samples=%d", maxSamples);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
  }

  LOGI("done");
  return 0;
}
