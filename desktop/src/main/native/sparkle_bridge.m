// Sparkle JNI 桥（macOS）：把 Kotlin 调用切到 AppKit 主线程交给 SPUStandardUpdaterController。
// 只有实例所有者（lock.isOwner）调 nativeStart 才创建并启动 updater；只读实例读取开关不启动调度。
// 非沙盒 ad-hoc 包不走 XPCServices，框架与辅助程序在打包阶段统一做 ad-hoc 重签。
#import <AppKit/AppKit.h>
#import <Foundation/Foundation.h>
#import <Sparkle/Sparkle.h>
#include <jni.h>
#include <pthread.h>

typedef void (^DZBlock)(void);

static SPUStandardUpdaterController *gController = nil;
static BOOL gStarted = NO;
static BOOL gStartFailed = NO;

static void runOnMainSync(DZBlock block) {
    if (pthread_main_np()) {
        block();
    } else {
        dispatch_sync(dispatch_get_main_queue(), block);
    }
}

static void runOnMainAsync(DZBlock block) {
    if (pthread_main_np()) {
        block();
    } else {
        dispatch_async(dispatch_get_main_queue(), block);
    }
}

// 只在 AppKit 主线程调用；startUpdater 失败或异常只记一次失败状态，不重复重试，交由 Kotlin 回退通用更新检查。
static SPUUpdater *startOwnerUpdater(void) {
    if (gStarted) return gController.updater;
    if (gStartFailed) return nil;
    @try {
        gController = [[SPUStandardUpdaterController alloc] initWithStartingUpdater:NO
                                                                   updaterDelegate:nil
                                                                userDriverDelegate:nil];
        NSError *error = nil;
        if (gController == nil || ![gController.updater startUpdater:&error]) {
            NSLog(@"[SparkleBridge] startUpdater failed: %@", error);
            gStartFailed = YES;
            gController = nil;
            return nil;
        }
        gStarted = YES;
        return gController.updater;
    } @catch (NSException *exception) {
        NSLog(@"[SparkleBridge] startUpdater threw %@: %@", exception.name, exception.reason);
        gStartFailed = YES;
        gController = nil;
        return nil;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_xjtu_toolbox_desktop_SparkleBridge_nativeAvailable(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    NSString *feed = [[NSBundle mainBundle] objectForInfoDictionaryKey:@"SUFeedURL"];
    NSString *pubKey = [[NSBundle mainBundle] objectForInfoDictionaryKey:@"SUPublicEDKey"];
    return (NSClassFromString(@"SPUStandardUpdaterController") != Nil && feed.length > 0 && pubKey.length > 0)
        ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_xjtu_toolbox_desktop_SparkleBridge_nativeStart(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    __block BOOL started = NO;
    runOnMainSync(^{
        started = startOwnerUpdater() != nil;
    });
    return started ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_xjtu_toolbox_desktop_SparkleBridge_nativeCheckForUpdates(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    runOnMainAsync(^{
        if (gStarted) [gController.updater checkForUpdates];
    });
}

JNIEXPORT jboolean JNICALL
Java_com_xjtu_toolbox_desktop_SparkleBridge_nativeGetAutomaticallyChecks(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    __block BOOL value = YES;
    runOnMainSync(^{
        if (gStarted) {
            value = gController.updater.automaticallyChecksForUpdates;
        } else {
            // 未启动调度时不创建控制器：直接读持久化键（与 SUUpdaterSettings 的 SUEnableAutomaticChecks 一致）
            NSUserDefaults *defaults = [NSUserDefaults standardUserDefaults];
            id stored = [defaults objectForKey:@"SUEnableAutomaticChecks"];
            if (stored != nil) {
                value = [defaults boolForKey:@"SUEnableAutomaticChecks"];
            } else {
                id plistDefault = [[NSBundle mainBundle] objectForInfoDictionaryKey:@"SUEnableAutomaticChecks"];
                value = plistDefault != nil ? [plistDefault boolValue] : YES;
            }
        }
    });
    return value ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_xjtu_toolbox_desktop_SparkleBridge_nativeSetAutomaticallyChecks(JNIEnv *env, jobject self, jboolean enabled) {
    (void)env; (void)self;
    BOOL flag = (enabled == JNI_TRUE);
    runOnMainAsync(^{
        if (gStarted) gController.updater.automaticallyChecksForUpdates = flag;
    });
}
