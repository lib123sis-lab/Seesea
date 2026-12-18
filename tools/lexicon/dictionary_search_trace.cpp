// SPDX-License-Identifier: LGPL-2.1-or-later
// Host-only controlled experiments. Never replaces the Android engine or its defaults.
#include <libime/pinyin/pinyinime.h>
#include <libime/pinyin/pinyincontext.h>
#include <libime/pinyin/pinyindictionary.h>
#include <libime/core/userlanguagemodel.h>
#include <iomanip>
#include <iostream>
#include <limits>
#include <memory>
#include <string>

int main(int argc, char **argv) {
    if (argc < 4) return 2;
    const std::string root=argv[1], profile=argv[3];
    if (profile!="default" && profile!="frame-unlimited" && profile!="beam-unlimited" && profile!="full-match-downloads") return 3;
    auto dict=std::make_unique<libime::PinyinDictionary>();
    while(dict->dictSize()<5) dict->addEmptyDict();
    dict->load(0,(root+"/usr/share/libime/sc.dict").c_str(),libime::PinyinDictFormat::Binary);
    dict->load(2,(root+"/usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict").c_str(),libime::PinyinDictFormat::Binary);
    dict->load(3,argv[2],libime::PinyinDictFormat::Binary);
    dict->load(4,(root+"/usr/share/fcitx5/pinyin/dictionaries/personal-cn.dict").c_str(),libime::PinyinDictFormat::Binary);
    for(int i=4;i<argc;i++) {
        dict->addEmptyDict(); const auto index=dict->dictSize()-1;
        dict->load(index,argv[i],libime::PinyinDictFormat::Binary);
        if(profile=="full-match-downloads") dict->setFlags(index,libime::PinyinDictFlag::FullMatch);
    }
    auto model=std::make_unique<libime::UserLanguageModel>((root+"/usr/share/libime/zh_CN.lm").c_str());
    libime::PinyinIME ime(std::move(dict),std::move(model));
    ime.setNBest(20);
    if(profile=="frame-unlimited") ime.setFrameSize(0);
    if(profile=="beam-unlimited") ime.setBeamSize(0);
    std::cout<<std::setprecision(std::numeric_limits<float>::max_digits10);
    std::string line; size_t fixture=0;
    while(std::getline(std::cin,line)) {
        const auto tab=line.find('\t');
        if(tab==std::string::npos || line.size()>512) return 4;
        const auto query=line.substr(0,tab),target=line.substr(tab+1);
        libime::PinyinContext context(&ime); context.type(query);
        std::cout<<"#\t"<<fixture++<<"\t"<<context.candidates().size()<<"\n";
        size_t rank=0;
        for(const auto &candidate:context.candidates()) {
            ++rank; const auto word=candidate.toString();
            if(rank<=20 || word==target) std::cout<<rank<<"\t"<<word<<"\t"<<candidate.score()<<"\n";
        }
    }
}
