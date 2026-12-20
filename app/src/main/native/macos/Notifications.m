#import <Foundation/Foundation.h>
#import <UserNotifications/UserNotifications.h>
#include <jni.h>

// Keep this in the signed application process so Notification Center uses its bundle and icon.
@interface JLNotificationDelegate : NSObject <UNUserNotificationCenterDelegate>
@end
@implementation JLNotificationDelegate
- (void)userNotificationCenter:(UNUserNotificationCenter *)center
       willPresentNotification:(UNNotification *)notification
         withCompletionHandler:(void (^)(UNNotificationPresentationOptions))completion {
    completion(UNNotificationPresentationOptionBanner | UNNotificationPresentationOptionList);
}
@end

JNIEXPORT void JNICALL Java_com_jlshell_app_MacNotifications_post(JNIEnv *env, jclass cls, jstring summary) {
    @autoreleasepool {
        if (!NSBundle.mainBundle.bundleIdentifier.length || !summary) return;
        const jchar *chars = (*env)->GetStringChars(env, summary, NULL);
        if (!chars) return;
        NSString *body = [[NSString alloc] initWithCharacters:chars length:(*env)->GetStringLength(env, summary)];
        (*env)->ReleaseStringChars(env, summary, chars);
        dispatch_async(dispatch_get_main_queue(), ^{
            static JLNotificationDelegate *delegate;
            UNUserNotificationCenter *center = UNUserNotificationCenter.currentNotificationCenter;
            if (!center.delegate) {
                delegate = [JLNotificationDelegate new];
                center.delegate = delegate;
            }
            [center requestAuthorizationWithOptions:UNAuthorizationOptionAlert
                                  completionHandler:^(BOOL granted, NSError *error) {
                if (!granted || error) return;
                UNMutableNotificationContent *content = [UNMutableNotificationContent new];
                content.title = NSBundle.mainBundle.infoDictionary[@"CFBundleName"] ?: @"JLShell";
                content.body = body;
                UNNotificationRequest *request = [UNNotificationRequest
                    requestWithIdentifier:NSUUID.UUID.UUIDString content:content trigger:nil];
                [center addNotificationRequest:request withCompletionHandler:nil];
            }];
        });
    }
}
