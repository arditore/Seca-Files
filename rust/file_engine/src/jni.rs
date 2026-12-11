//! The JNI entry points, named after `com.seca.core.files.engine.NativeBridge`.
//!
//! Written against `jni-sys` directly. The functions trade only integers and one byte array,
//! which is three calls into the JNI function table; the `jni` crate would bring a dozen
//! dependencies to wrap them.

use jni_sys::{jbyteArray, jclass, jint, jlong, jsize, jstring, JNIEnv};
use std::fs::File;
use std::mem::ManuallyDrop;
use std::os::fd::FromRawFd;
use std::ptr;

use crate::{guarded, hash_range, hash_sample, HASH_LEN};

/// Borrows a descriptor owned by the caller. `ManuallyDrop` because the caller closes it: a
/// `File` dropped here would close it under Kotlin's feet.
fn borrow(fd: jint) -> ManuallyDrop<File> {
    // SAFETY: the descriptor is valid for the duration of the call, as the Kotlin side holds
    // its ParcelFileDescriptor open until we return, and it is never closed from here.
    ManuallyDrop::new(unsafe { File::from_raw_fd(fd) })
}

/// Copies a hash into a new Java `byte[]`, or returns null if the VM could not allocate one
/// (it has then already raised `OutOfMemoryError`).
unsafe fn to_java(env: *mut JNIEnv, bytes: &[u8; HASH_LEN]) -> jbyteArray {
    let functions = &**env;
    let (Some(new_array), Some(set_region)) = (functions.NewByteArray, functions.SetByteArrayRegion) else {
        return ptr::null_mut();
    };
    let array = new_array(env, HASH_LEN as jsize);
    if array.is_null() {
        return ptr::null_mut();
    }
    set_region(env, array, 0, HASH_LEN as jsize, bytes.as_ptr().cast());
    array
}

/// `byte[] blake3Range(int fd, long offset, long length)`: null when the read failed; Kotlin
/// turns that into an `IOException` with the path it knows and this side does not.
#[no_mangle]
pub unsafe extern "system" fn Java_com_seca_core_files_engine_NativeBridge_blake3Range(
    env: *mut JNIEnv,
    _class: jclass,
    fd: jint,
    offset: jlong,
    length: jlong,
) -> jbyteArray {
    if offset < 0 {
        return ptr::null_mut();
    }
    match guarded(move || hash_range(&borrow(fd), offset as u64, length)) {
        Ok(hash) => to_java(env, &hash),
        Err(_) => ptr::null_mut(),
    }
}

/// `byte[] blake3Sample(int fd, long size, long sample)`: the head-and-tail fingerprint.
#[no_mangle]
pub unsafe extern "system" fn Java_com_seca_core_files_engine_NativeBridge_blake3Sample(
    env: *mut JNIEnv,
    _class: jclass,
    fd: jint,
    size: jlong,
    sample: jlong,
) -> jbyteArray {
    if size < 0 || sample < 0 {
        return ptr::null_mut();
    }
    match guarded(move || hash_sample(&borrow(fd), size as u64, sample as u64)) {
        Ok(hash) => to_java(env, &hash),
        Err(_) => ptr::null_mut(),
    }
}

/// `String version()`: which engine is loaded, for the About screen.
#[no_mangle]
pub unsafe extern "system" fn Java_com_seca_core_files_engine_NativeBridge_version(
    env: *mut JNIEnv,
    _class: jclass,
) -> jstring {
    let text = concat!("file_engine ", env!("CARGO_PKG_VERSION"), "\0");
    match (**env).NewStringUTF {
        Some(new_string) => new_string(env, text.as_ptr().cast()),
        None => ptr::null_mut(),
    }
}
