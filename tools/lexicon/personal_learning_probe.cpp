// SPDX-License-Identifier: LGPL-2.1-or-later
// Host-only synthetic fixture session; never loads a user's private history.
#include <libime/pinyin/pinyinime.h>
#include <libime/pinyin/pinyincontext.h>
#include <libime/pinyin/pinyindictionary.h>
#include <libime/core/userlanguagemodel.h>
#include <iostream>
#include <memory>
#include <sstream>

static std::unique_ptr<libime::PinyinIME> engine(const std::string &root,const char *daily) {
    auto dict=std::make_unique<libime::PinyinDictionary>();
    while(dict->dictSize()<5) dict->addEmptyDict();
    dict->load(0,(root+"/usr/share/libime/sc.dict").c_str(),libime::PinyinDictFormat::Binary);
    dict->load(2,(root+"/usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict").c_str(),libime::PinyinDictFormat::Binary);
    dict->load(3,daily,libime::PinyinDictFormat::Binary);
    dict->load(4,(root+"/usr/share/fcitx5/pinyin/dictionaries/personal-cn.dict").c_str(),libime::PinyinDictFormat::Binary);
    auto model=std::make_unique<libime::UserLanguageModel>((root+"/usr/share/libime/zh_CN.lm").c_str());
    auto result=std::make_unique<libime::PinyinIME>(std::move(dict),std::move(model));
    result->setNBest(20); return result;
}

static size_t rank(libime::PinyinContext &context,const std::string &target) {
    size_t position=0;
    for(const auto &candidate:context.candidates()) {
        if(candidate.toString()==target) return position+1;
        ++position;
    }
    return 0;
}

int main(int argc,char **argv) {
    if(argc!=5) return 2;
    const std::string query=argv[3],target=argv[4];
    auto original=engine(argv[1],argv[2]);
    libime::PinyinContext session(original.get()); session.type(query);
    const auto before=rank(session,target);
    if(!before) return 3;
    session.select(before-1);
    if(!session.selected() || session.selectedSentence()!=target) return 4;
    session.learn();
    std::ostringstream history,words;
    original->model()->save(history);
    original->dict()->save(1,words,libime::PinyinDictFormat::Binary);
    session.clear(); session.type(query);
    const auto learned=rank(session,target);
    auto restored=engine(argv[1],argv[2]);
    std::istringstream historyInput(history.str()),wordInput(words.str());
    restored->dict()->load(1,wordInput,libime::PinyinDictFormat::Binary);
    restored->model()->load(historyInput);
    libime::PinyinContext restoredSession(restored.get()); restoredSession.type(query);
    const auto reloaded=rank(restoredSession,target);
    auto fresh=engine(argv[1],argv[2]);
    libime::PinyinContext freshSession(fresh.get()); freshSession.type(query);
    const auto unchanged=rank(freshSession,target);
    std::cout<<"before\t"<<before<<"\nlearned\t"<<learned<<"\nrestored\t"<<reloaded
        <<"\nfresh\t"<<unchanged<<"\nhistoryBytes\t"<<history.str().size()
        <<"\nuserDictionaryBytes\t"<<words.str().size()<<"\n";
    return learned==1 && reloaded==1 && unchanged==before ? 0 : 5;
}
