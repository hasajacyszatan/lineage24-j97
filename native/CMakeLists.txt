cmake_minimum_required(VERSION 3.22.1)
project(j97booter C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

# The three native programs are built as PIE executables and packaged under
# jniLibs/arm64-v8a as lib*.so (extractNativeLibs=true), so Android extracts
# them with +x and we can exec them via su without violating W^X.
set(J97_JNILIBS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../app/src/main/jniLibs/${ANDROID_ABI}")

function(j97_add_executable name main_src out_name)
    add_executable(${name} ${main_src})
    target_compile_options(${name} PRIVATE -Wall -Wextra -Wno-unused-parameter -O2 -fPIE)
    target_link_options(${name} PRIVATE -pie)
    set_target_properties(${name} PROPERTIES
        PREFIX "lib"
        OUTPUT_NAME "${out_name}"
        SUFFIX ".so")
    add_custom_command(TARGET ${name} POST_BUILD
        COMMAND ${CMAKE_COMMAND} -E make_directory "${J97_JNILIBS_DIR}"
        COMMAND ${CMAKE_COMMAND} -E copy "$<TARGET_FILE:${name}>" "${J97_JNILIBS_DIR}/lib${out_name}.so"
        COMMENT "Staging lib${out_name}.so into jniLibs/${ANDROID_ABI}")
endfunction()

j97_add_executable(usbguard usbguard/usbguard.c usbguard)

j97_add_executable(j97boot j97boot/j97boot.c j97boot)

j97_add_executable(adb adb/adb.c adb)
target_sources(adb PRIVATE adb/rsa.c)
