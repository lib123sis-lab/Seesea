// SPDX-License-Identifier: LGPL-2.1-or-later
// Read-only host diagnostic. No history, score adjustment, or Android replacement.
#include <libime/pinyin/pinyinime.h>
#include <libime/pinyin/pinyincontext.h>
#include <libime/pinyin/pinyindictionary.h>
#include <libime/core/userlanguagemodel.h>
#include <iomanip>
#include <iostream>
#include <limits>
#include <memory>

int main(int argc, char **argv) {
    if (argc < 5) return 2;
    const std::string root=argv[1], query=argv[3], target=argv[4];
    auto dict=std::make_unique<libime::PinyinDictionary>();
    while(dict->dictSize()<5) dict->addEmptyDict();
    dict->load(0,(root+"/usr/share/libime/sc.dict").c_str(),libime::PinyinDictFormat::Binary);
    dict->load(2,(root+"/usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict").c_str(),libime::PinyinDictFormat::Binary);
    dict->load(3,argv[2],libime::PinyinDictFormat::Binary);
    dict->load(4,(root+"/usr/share/fcitx5/pinyin/dictionaries/personal-cn.dict").c_str(),libime::PinyinDictFormat::Binary);
    for(int i=5;i<argc;i++) {
        dict->addEmptyDict();
        dict->load(dict->dictSize()-1,argv[i],libime::PinyinDictFormat::Binary);
    }
    auto model=std::make_unique<libime::UserLanguageModel>((root+"/usr/share/libime/zh_CN.lm").c_str());
    libime::PinyinIME ime(std::move(dict),std::move(model));
    ime.setNBest(20);
    libime::PinyinContext context(&ime); context.type(query);
    std::cout<<std::setprecision(std::numeric_limits<float>::max_digits10);
    const auto targetIndex=ime.model()->index(target);
    std::cout<<"T\t"<<target<<"\t"<<targetIndex<<"\t"<<ime.model()->isUnknown(targetIndex,target)
        <<"\t"<<ime.model()->singleWordScore(ime.model()->nullState(),target)<<"\n";
    size_t rank=0;
    for(const auto &candidate:context.candidates()) {
        ++rank;
        if(rank>20 && candidate.toString()!=target) continue;
        std::cout<<"C\t"<<rank<<"\t"<<candidate.toString()<<"\t"<<candidate.score()<<"\t"<<candidate.size()<<"\n";
        auto state=ime.model()->nullState();
        float pathScore=0;
        for(const auto *node:candidate.sentence()) {
            libime::State next;
            const float transition=ime.model()->score(state,*node,next);
            pathScore+=transition+node->cost();
            state=next;
            std::cout<<"N\t"<<rank<<"\t"<<node->word()<<"\t"<<node->from()->index()<<"\t"<<node->to()->index()
                <<"\t"<<node->cost()<<"\t"<<node->score()<<"\t"<<node->idx()
                <<"\t"<<ime.model()->isUnknown(node->idx(),node->word())
                <<"\t"<<transition<<"\n";
        }
        if(!candidate.sentence().empty() && candidate.sentence().back()->to()->index()==query.size()) {
            libime::State next;
            const float eos=ime.model()->score(state,libime::WordNode("",ime.model()->endSentence()),next);
            std::cout<<"P\t"<<rank<<"\t"<<pathScore<<"\t"<<eos<<"\t"<<pathScore+eos<<"\n";
        }
    }
}
