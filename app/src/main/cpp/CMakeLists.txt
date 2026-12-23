cmake_minimum_required(VERSION 3.22.1)
project(serena_jtalk_frontend C)
# Only the Style-Bert-VITS2 text front end is built here. libopenjtalk_jni.so (Open JTalk with
# HTS) is prebuilt in src/main/jniLibs and is looked up at run time with dlsym.
add_library(serena_jtalk_frontend SHARED serena_jtalk_frontend.c)
target_link_libraries(serena_jtalk_frontend dl log)
