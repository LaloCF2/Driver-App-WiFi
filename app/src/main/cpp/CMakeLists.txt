cmake_minimum_required(VERSION 3.22.1)
project(wifidriver C)
set(CMAKE_C_STANDARD 11)
set(CMAKE_C_EXTENSIONS ON)
add_library(wifidriver SHARED
    jni.c usbfs.c ap.c drv.c nat.c net.c net6.c noise.c sae.c suma.c filtro.c casa.c mal.c wg.c wpa.c crypto.c
    vendor/aicwf_compat_8800dc.c vendor/msg_tx_extract.c vendor/platform_extract.c)
target_include_directories(wifidriver PRIVATE .)
# "shim" imita cabeceras del kernel: solo lo ve el codigo que viene del driver original
set_source_files_properties(drv.c vendor/aicwf_compat_8800dc.c vendor/msg_tx_extract.c vendor/platform_extract.c
    PROPERTIES INCLUDE_DIRECTORIES "${CMAKE_CURRENT_SOURCE_DIR}/shim;${CMAKE_CURRENT_SOURCE_DIR}/vendor")
target_compile_options(wifidriver PRIVATE -O2 -Wall -Wextra -Wno-unused-parameter -Wno-unused-function -Wno-unused-variable
    -Wno-unused-but-set-variable -Wno-sign-compare -Wno-gnu-variable-sized-type-not-at-end -Werror=implicit-function-declaration -fvisibility=hidden)
option(SIMULADOR "Acepta el adaptador simulado" OFF)
if(SIMULADOR)
    target_sources(wifidriver PRIVATE simulador.c)
    target_compile_definitions(wifidriver PRIVATE SIMULADOR)
endif()
target_link_options(wifidriver PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(wifidriver android log)
