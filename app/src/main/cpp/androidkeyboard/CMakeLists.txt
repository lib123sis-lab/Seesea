add_definitions(-DFCITX_GETTEXT_DOMAIN=\"fcitx5-android\")

add_library(androidkeyboard MODULE androidkeyboard.cpp)
find_path(FCITX5_KEYBOARD_SOURCE_DIR chardata.h
        HINTS "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../lib/fcitx5/src/main/cpp/fcitx5/src/im/keyboard"
        REQUIRED)
target_include_directories(androidkeyboard PRIVATE "${FCITX5_KEYBOARD_SOURCE_DIR}")
target_link_libraries(androidkeyboard Fcitx5::Core Fcitx5::Utils Fcitx5::Module::Spell)

configure_file(androidkeyboard.conf.in.in androidkeyboard.conf.in @ONLY)
fcitx5_translate_desktop_file(${CMAKE_CURRENT_BINARY_DIR}/androidkeyboard.conf.in androidkeyboard.conf)
install(FILES "${CMAKE_CURRENT_BINARY_DIR}/androidkeyboard.conf"
        DESTINATION "${FCITX_INSTALL_PKGDATADIR}/addon"
        COMPONENT config)