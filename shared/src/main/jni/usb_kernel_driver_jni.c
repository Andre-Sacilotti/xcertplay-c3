#include <errno.h>
#include <jni.h>
#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>

/*
 * Raw usbfs ioctls that Android's USB host API does not expose.
 *
 * UsbDeviceConnection.releaseInterface() always issues USBDEVFS_CONNECT afterwards, so a kernel
 * driver (snd-usb-audio, usbhid...) rebinds at once, and the kernel refuses SETCONFIGURATION with
 * EBUSY while any interface is bound. USBDEVFS_DISCONNECT detaches the driver without claiming the
 * interface, like libusb_detach_kernel_driver(), so the configuration can then change.
 */

/* Detaches the driver bound to interface `ifno`. Returns 0, or -errno (-ENODATA: nothing bound). */
JNIEXPORT jint JNICALL
Java_com_shilapi_xcertplay_transport_UsbKernelDriverNative_detach(
        JNIEnv *env, jobject receiver, jint fd, jint ifno) {
    (void) env;
    (void) receiver;
    struct usbdevfs_ioctl command;
    command.ifno = ifno;
    command.ioctl_code = USBDEVFS_DISCONNECT;
    command.data = NULL;
    return ioctl(fd, USBDEVFS_IOCTL, &command) < 0 ? -errno : 0;
}

/* Selects configuration `value`. Returns 0, or -errno (-EBUSY: an interface is still bound). */
JNIEXPORT jint JNICALL
Java_com_shilapi_xcertplay_transport_UsbKernelDriverNative_setConfiguration(
        JNIEnv *env, jobject receiver, jint fd, jint value) {
    (void) env;
    (void) receiver;
    unsigned int configuration = (unsigned int) value;
    return ioctl(fd, USBDEVFS_SETCONFIGURATION, &configuration) < 0 ? -errno : 0;
}
