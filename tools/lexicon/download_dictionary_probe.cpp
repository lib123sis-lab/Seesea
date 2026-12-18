// SPDX-License-Identifier: LGPL-2.1-or-later
#include <libime/pinyin/pinyinime.h>
#include <libime/pinyin/pinyincontext.h>
#include <libime/pinyin/pinyindictionary.h>
#include <libime/core/userlanguagemodel.h>
#include <iostream>
#include <memory>
#include <string>

// Batch diagnostic only: one real engine/model, a new uncommitted context per fixture.
// No learning or Android native library replacement.
int main(int argc, char **argv) {
    if (argc < 3) return 2;
    std::string root = argv[1];
    auto dict = std::make_unique<libime::PinyinDictionary>();
    while (dict->dictSize() < 5) dict->addEmptyDict();
    dict->load(0, (root + "/usr/share/libime/sc.dict").c_str(), libime::PinyinDictFormat::Binary);
    dict->load(2, (root + "/usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict").c_str(), libime::PinyinDictFormat::Binary);
    dict->load(3, argv[2], libime::PinyinDictFormat::Binary);
    dict->load(4, (root + "/usr/share/fcitx5/pinyin/dictionaries/personal-cn.dict").c_str(), libime::PinyinDictFormat::Binary);
    for (int arg = 3; arg < argc; ++arg) {
        dict->addEmptyDict();
        dict->load(dict->dictSize() - 1, argv[arg], libime::PinyinDictFormat::Binary);
    }
    auto model = std::make_unique<libime::UserLanguageModel>((root + "/usr/share/libime/zh_CN.lm").c_str());
    libime::PinyinIME ime(std::move(dict), std::move(model));
    ime.setNBest(20);
    std::string query;
    size_t fixture = 0;
    while (std::getline(std::cin, query)) {
        if (!query.empty() && query.back() == '\r') query.pop_back();
        if (query.size() > 256 || query.find('\t') != std::string::npos) return 3;
        std::cout << "#\t" << fixture++ << "\n";
        libime::PinyinContext context(&ime);
        context.type(query);
        size_t rank = 0;
        for (const auto &candidate : context.candidates()) {
            std::cout << ++rank << "\t" << candidate.toString() << "\t" << candidate.score() << "\n";
            if (rank == 20) break;
        }
    }
}
