// SPDX-License-Identifier: LGPL-2.1-or-later
// Synthetic host experiment only. Never loads or edits a device's personal history.
#include <libime/core/historybigram.h>
#include <sstream>
#include <iostream>
#include <stdexcept>

static std::string save(libime::HistoryBigram &history) {
    std::ostringstream out; history.save(out); return out.str();
}
static void load(libime::HistoryBigram &history, const std::string &data) {
    std::istringstream in(data); history.load(in);
}
static void check(bool condition, const char *name) {
    if (!condition) throw std::runtime_error(name);
    std::cout << "PASS " << name << '\n';
}
int main() {
    // The word already had trusted history before the mistaken temporary event.
    libime::HistoryBigram base;
    base.add(std::vector<std::string>{"今天", "在见"});
    const auto baseline = save(base);
    libime::HistoryBigram learned; load(learned, baseline);
    learned.add(std::vector<std::string>{"今天", "在见"}); // mistaken event
    learned.add(std::vector<std::string>{"明天", "再见"}); // unrelated later event
    const auto withBoth = save(learned);
    check(!learned.isUnknown("在见") && !learned.isUnknown("再见"), "both learned words exist");

    libime::HistoryBigram forgotten; load(forgotten, withBoth);
    forgotten.forget("在见");
    check(forgotten.isUnknown("在见"), "forget erases trusted history of whole word");
    check(!forgotten.isUnknown("再见"), "forget preserves unrelated word");

    libime::HistoryBigram naive; load(naive, baseline);
    check(naive.isUnknown("再见"), "whole-snapshot rollback loses later unrelated learning");

    libime::HistoryBigram replay; load(replay, baseline);
    replay.add(std::vector<std::string>{"明天", "再见"}); // replay only accepted later event
    check(!replay.isUnknown("在见"), "journal reconstruction preserves earlier trusted word");
    check(!replay.isUnknown("再见"), "journal reconstruction preserves later unrelated word");
    check(save(replay) != withBoth, "rejected event is absent from reconstructed statistics");
    libime::HistoryBigram restored; load(restored, save(replay));
    check(save(restored) == save(replay), "reconstructed history survives serialization reload");
    check(save(base) == baseline, "source baseline remains unchanged");
    std::cout << "9 checks; host HistoryBigram only, not Android candidate identity or ranking integration\n";
}
