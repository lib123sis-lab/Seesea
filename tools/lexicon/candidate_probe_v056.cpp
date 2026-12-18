#include <libime/pinyin/pinyinime.h>
#include <libime/pinyin/pinyincontext.h>
#include <libime/pinyin/pinyindictionary.h>
#include <libime/core/userlanguagemodel.h>
#include <iostream>
#include <memory>
int main(int argc,char**argv){
 if(argc<4)return 2;
 std::string root=argv[1]; auto dict=std::make_unique<libime::PinyinDictionary>(); while(dict->dictSize()<5)dict->addEmptyDict();
 dict->load(0,(root+"/usr/share/libime/sc.dict").c_str(),libime::PinyinDictFormat::Binary);
 dict->load(2,(root+"/usr/share/fcitx5/pinyin/dictionaries/modern-cn.dict").c_str(),libime::PinyinDictFormat::Binary);
 dict->load(3,argv[2],libime::PinyinDictFormat::Binary);
 dict->load(4,(root+"/usr/share/fcitx5/pinyin/dictionaries/personal-cn.dict").c_str(),libime::PinyinDictFormat::Binary);
 for(int arg=4;arg<argc;arg++){dict->addEmptyDict();dict->load(dict->dictSize()-1,argv[arg],libime::PinyinDictFormat::Binary);}
 auto model=std::make_unique<libime::UserLanguageModel>((root+"/usr/share/libime/zh_CN.lm").c_str());
 libime::PinyinIME ime(std::move(dict),std::move(model));ime.setNBest(20);libime::PinyinContext context(&ime);context.type(argv[3]);
 size_t i=0;for(const auto& c:context.candidates()){std::cout<<++i<<"\t"<<c.toString()<<"\t"<<c.score()<<"\n";if(i==20)break;}
}
