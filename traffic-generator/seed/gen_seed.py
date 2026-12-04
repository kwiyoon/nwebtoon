#!/usr/bin/env python3
"""부하 테스트용 시드 데이터 생성기.

테이블마다 CSV 하나(헤더 없음, 쉼표 구분, NULL은 \\N)와 manifest.json을 만든다.
같은 --seed, --anchor면 항상 같은 파일이 나온다.

사용: python3 gen_seed.py [--scale 1.0] [--out <폴더>] [--seed 20261203]
출력 기본값은 저장소 밖 $SEED_HOME/data (SEED_HOME 기본값: 저장소와 나란한 nwebtoon-seed)
"""
import argparse
import hashlib
import json
import os
import time
import uuid
from datetime import datetime, timedelta

import numpy as np

EPOCH = datetime(1970, 1, 1)
DAY = 86400
NULL = "\\N"
CHUNK = 500_000
IMG_HOST = "https://img.example.com"


def ts_to_str(arr):
    """epoch 초(KST 기준, 시간대 없음)를 'YYYY-MM-DD HH:MM:SS' 문자열 배열로 바꾼다."""
    s = np.datetime_as_string(np.asarray(arr, dtype="int64").astype("datetime64[s]"))
    return np.char.replace(s, "T", " ")


def hx(x):
    return "%08x" % ((int(x) * 2654435761) & 0xFFFFFFFF)


def to_strs(col):
    if isinstance(col, np.ndarray):
        if col.dtype.kind in "iu":
            return col.astype(str).tolist()
        return col.tolist()
    return [str(v) for v in col]


def write_csv(path, cols):
    n = len(cols[0])
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        for s in range(0, n, CHUNK):
            parts = [to_strs(c[s:s + CHUNK]) for c in cols]
            f.write("\n".join(",".join(r) for r in zip(*parts)))
            f.write("\n")
    return n


def latest_open_ts(anchor, weekday):
    """기준 시각 이전(포함)에서 가장 가까운, 해당 요일 23:00."""
    for delta in range(8):
        day = anchor.date() - timedelta(days=delta)
        if day.weekday() == weekday:
            dt = datetime(day.year, day.month, day.day, 23, 0, 0)
            if dt <= anchor:
                return int((dt - EPOCH).total_seconds())
    raise RuntimeError("unreachable")


def solve_zipf_alpha(n, top_share):
    """가장 인기 있는 작품이 전체 관심작품의 top_share를 갖도록 쏠림 계수(alpha)를 찾는다."""
    ranks = np.arange(1, n + 1, dtype=float)

    def share(a):
        return 1.0 / np.sum(ranks ** -a)

    if share(0.0) >= top_share:
        return 0.0
    lo, hi = 0.0, 5.0
    for _ in range(60):
        mid = (lo + hi) / 2
        if share(mid) < top_share:
            lo = mid
        else:
            hi = mid
    return (lo + hi) / 2


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--scale", type=float, default=1.0)
    seed_home = os.environ.get("SEED_HOME") or os.path.join(
        os.path.dirname(os.path.abspath(__file__)), "..", "..", "..", "nwebtoon-seed"
    )
    ap.add_argument("--out", default=os.path.join(seed_home, "data"))
    ap.add_argument("--seed", type=int, default=20261203)
    ap.add_argument("--anchor", default="2026-12-03 12:00:00",
                    help="기준 시각(KST). 이 시각 전에 공개된 회차는 공개 완료로 본다.")
    args = ap.parse_args()

    t0 = time.time()
    out = os.path.abspath(args.out)
    os.makedirs(out, exist_ok=True)
    rng = np.random.default_rng(args.seed)
    anchor = datetime.strptime(args.anchor, "%Y-%m-%d %H:%M:%S")
    A = int((anchor - EPOCH).total_seconds())

    n_work = max(10, round(1000 * args.scale))
    n_user = round(1_000_000 * args.scale)
    n_author = n_work  # 사용자 1~n_work번은 작가, 작품 w의 작가는 w번 사용자
    n_reader = n_user - n_author
    top_k = max(1, round(0.02 * n_work))
    n_reserved = max(top_k, round(0.10 * n_work))
    log = lambda m: print("[%6.1fs] %s" % (time.time() - t0, m), flush=True)

    # ---------- 작품 ----------
    wd = np.arange(n_work) % 7
    rng.shuffle(wd)  # 작품별 요일 번호(월=0), 요일마다 고르게 배분
    perm = rng.permutation(n_work)  # perm[r] = 인기 순위 r번 작품의 인덱스
    alpha = solve_zipf_alpha(n_work, 0.10)
    pw_rank = np.arange(1, n_work + 1, dtype=float) ** -alpha
    pw_rank /= pw_rank.sum()
    pw = np.zeros(n_work)
    pw[perm] = pw_rank  # 작품별 인기 비중 (인덱스 0..n_work-1)
    top_works = np.sort(perm[:top_k]) + 1  # 작품 번호(1부터)

    reserved = np.zeros(n_work, dtype=bool)
    reserved[perm[:top_k]] = True
    rest = perm[top_k:]
    reserved[rng.choice(rest, n_reserved - top_k, replace=False)] = True

    n_ep_raw = rng.lognormal(0.0, 0.6, n_work)
    # 작품별 회차 수: 편차를 두고 20~250 범위로 자르며, 합계가 작품당 평균 100이 되도록 조정
    ep_target = 100 * n_work
    scale_f = 1.0
    for _ in range(30):
        n_ep = np.clip(np.rint(n_ep_raw / n_ep_raw.mean() * 100 * scale_f), 20, 250).astype(np.int64)
        if abs(int(n_ep.sum()) - ep_target) <= 5:
            break
        scale_f *= ep_target / n_ep.sum()
    n_rel = n_ep - reserved.astype(np.int64)  # 작품별 공개된 회차 수
    ep_start0 = np.cumsum(n_ep) - n_ep  # 작품별 첫 회차의 0부터 시작하는 위치
    n_total_ep = int(n_ep.sum())

    latest_open = np.array([latest_open_ts(anchor, int(d)) for d in wd], dtype=np.int64)
    first_open = latest_open - 7 * DAY * (n_rel - 1)

    free_work = rng.random(n_work) < 0.10
    price_work = np.where(free_work, 0, rng.choice([2, 3], n_work))
    free_days = rng.choice([14, 21], n_work)

    # ---------- 회차 (배열 계산, 위치 = 회차 번호 - 1) ----------
    ep_w = np.repeat(np.arange(1, n_work + 1), n_ep)
    ep_k = np.arange(n_total_ep) - np.repeat(ep_start0, n_ep) + 1
    ep_open = np.repeat(latest_open, n_ep) + 7 * DAY * (ep_k - np.repeat(n_rel, n_ep))
    ep_released = ep_k <= np.repeat(n_rel, n_ep)
    ep_price = np.repeat(price_work, n_ep)
    ep_free = np.where(ep_price > 0, ep_open + np.repeat(free_days, n_ep) * DAY, ep_open)
    ep_notified = np.where(ep_released, ep_open + rng.integers(1, 300, n_total_ep), -1)
    ep_created = ep_open - 7 * DAY

    # ---------- 사용자 ----------
    uid = np.arange(1, n_user + 1)
    u_created = A - rng.integers(400 * DAY, 1000 * DAY, n_user)
    u_role = np.where(uid <= n_author, "AUTHOR", "READER")
    u_name = np.array(["author-%d" % i if i <= n_author else "reader-%d" % i for i in uid])
    write_csv(os.path.join(out, "users.csv"), [uid, u_name, u_role, ts_to_str(u_created)])
    log("users %d" % n_user)

    # ---------- 작품 파일 ----------
    wid = np.arange(1, n_work + 1)
    weekdays = np.array(["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"])
    w_title = np.array(["작품 %d" % i for i in wid])
    w_desc = np.array(["시드 작품 %d" % i for i in wid])
    w_thumb = np.array(["%s/t/%d/thumb_%s.jpg" % (IMG_HOST, i, hx(i)) for i in wid])
    write_csv(os.path.join(out, "webtoons.csv"), [
        wid, wid, w_title, w_desc, weekdays[wd], w_thumb,
        np.full(n_work, 434), np.full(n_work, 330), ts_to_str(first_open - 14 * DAY)])
    log("webtoons %d" % n_work)

    # ---------- 회차 파일 ----------
    eid = np.arange(1, n_total_ep + 1)
    e_title = np.array(["%d화" % k for k in ep_k])
    e_thumb = np.array(["%s/e/%d/%d/thumb_%s.jpg" % (IMG_HOST, w, k, hx(i))
                        for w, k, i in zip(ep_w.tolist(), ep_k.tolist(), eid.tolist())])
    notified_str = np.where(ep_notified >= 0, ts_to_str(np.maximum(ep_notified, 0)), NULL)
    write_csv(os.path.join(out, "episodes.csv"), [
        eid, ep_w, ep_k, e_title, e_thumb, np.full(n_total_ep, 202), np.full(n_total_ep, 120),
        ts_to_str(ep_open), ts_to_str(ep_free), ep_price, notified_str,
        ts_to_str(ep_created), ts_to_str(ep_created)])
    log("episodes %d" % n_total_ep)

    # ---------- 회차 이미지 (줄 단위로 바로 기록) ----------
    img_cnt = np.clip(np.rint(rng.normal(30, 10, n_total_ep)), 5, 100).astype(np.int64)  # 평균 30장, 회차당 1~200장 범위 안
    n_img = int(img_cnt.sum())
    heights = rng.integers(1000, 2001, n_img).tolist()
    iid = 0
    with open(os.path.join(out, "episode_images.csv"), "w", encoding="utf-8", newline="\n") as f:
        buf = []
        for i in range(n_total_ep):
            w, k = int(ep_w[i]), int(ep_k[i])
            for s in range(1, int(img_cnt[i]) + 1):
                iid += 1
                buf.append("%d,%d,%d,%s/e/%d/%d/%03d_%s.jpg,690,%d" % (
                    iid, i + 1, s, IMG_HOST, w, k, s, hx(iid), heights[iid - 1]))
            if len(buf) >= 200_000:
                f.write("\n".join(buf) + "\n")
                buf = []
        if buf:
            f.write("\n".join(buf) + "\n")
    log("episode_images %d" % n_img)

    # ---------- 관심작품 ----------
    readers = np.arange(n_author + 1, n_user + 1)
    cnt = np.minimum(rng.negative_binomial(1, 0.25, n_reader), 60)  # 평균 약 3, 대부분 0~5, 일부만 많음
    ud = np.repeat(readers, cnt)
    wdr = rng.choice(n_work, size=len(ud), p=pw) + 1
    mult = n_work + 1
    keys = np.unique(ud.astype(np.int64) * mult + wdr)
    target = 3 * n_reader
    want = np.rint(target * pw).astype(np.int64)  # 작품별 목표 관심 등록자 수
    for _ in range(25):
        have = np.bincount(keys % mult, minlength=mult)[1:]
        deficit = np.maximum(want - have, 0)
        if deficit.sum() <= max(10, int(0.0005 * target)):
            break
        w_rep = np.repeat(np.arange(1, mult), deficit)
        u_new = rng.choice(readers, len(w_rep))
        keys = np.unique(np.concatenate([keys, u_new.astype(np.int64) * mult + w_rep]))
    sub_user, sub_work = keys // mult, keys % mult
    sub_created = A - rng.integers(DAY, 400 * DAY, len(keys))
    n_sub = len(keys)
    write_csv(os.path.join(out, "subscriptions.csv"), [
        np.arange(1, n_sub + 1), sub_user, sub_work, ts_to_str(sub_created)])
    sub_per_work = np.bincount(sub_work, minlength=n_work + 1)[1:]
    log("subscriptions %d (top work %d)" % (n_sub, sub_per_work.max()))

    # ---------- 알림: 관심작품의 최근 5회 공개분, 독자 일부만 ----------
    users_with_subs = np.unique(sub_user)
    sel = rng.choice(users_with_subs, min(round(0.10 * n_user), len(users_with_subs)), replace=False)
    m = np.isin(sub_user, sel)
    su, sw, sc = sub_user[m], sub_work[m], sub_created[m]
    n_u, n_e, n_c = [], [], []
    for j in range(5):
        e0 = ep_start0[sw - 1] + n_rel[sw - 1] - 1 - j
        ok = sc < ep_open[e0]
        n_u.append(su[ok])
        n_e.append(e0[ok] + 1)
        n_c.append(ep_notified[e0[ok]])
    nu, ne, nc = np.concatenate(n_u), np.concatenate(n_e), np.concatenate(n_c)
    order = np.lexsort((ne, nu))
    nu, ne, nc = nu[order], ne[order], nc[order]
    n_notif = len(nu)
    write_csv(os.path.join(out, "notifications.csv"), [
        np.arange(1, n_notif + 1), nu, ne, np.full(n_notif, "NEW_EPISODE"), ts_to_str(nc)])
    log("notifications %d" % n_notif)

    # ---------- 쿠키: 지갑, 열람권, 내역 ----------
    wallet_users = np.sort(rng.choice(readers, round(0.20 * n_reader), replace=False))
    n_wallet = len(wallet_users)
    paid_idx = np.nonzero((ep_price > 0) & ep_released & (ep_free > A))[0]
    pp = pw[ep_w[paid_idx] - 1]
    pp = pp / pp.sum()
    n_pass_each = np.minimum(rng.poisson(3, n_wallet), 10)
    pu = np.repeat(wallet_users, n_pass_each)
    pe = paid_idx[rng.choice(len(paid_idx), len(pu), p=pp)] + 1
    pk = np.unique(pu.astype(np.int64) * (n_total_ep + 1) + pe)
    pass_user, pass_ep = pk // (n_total_ep + 1), pk % (n_total_ep + 1)
    o = ep_open[pass_ep - 1]
    pass_at = np.minimum(o + 1 + (rng.random(len(pk)) * (A - o)).astype(np.int64), A)
    pass_price = ep_price[pass_ep - 1]
    n_pass = len(pk)
    write_csv(os.path.join(out, "episode_passes.csv"), [
        np.arange(1, n_pass + 1), pass_user, pass_ep, ts_to_str(pass_at)])
    log("episode_passes %d" % n_pass)

    widx = np.searchsorted(wallet_users, pass_user)
    first_use = np.full(n_wallet, A, dtype=np.int64)
    np.minimum.at(first_use, widx, pass_at)
    use_total = np.zeros(n_wallet, dtype=np.int64)
    np.add.at(use_total, widx, pass_price)

    c_cnt = 1 + np.minimum(rng.poisson(1, n_wallet), 4)
    c_user = np.repeat(wallet_users, c_cnt)
    c_widx = np.repeat(np.arange(n_wallet), c_cnt)
    c_start = np.cumsum(c_cnt) - c_cnt
    c_ord = np.arange(len(c_user)) - np.repeat(c_start, c_cnt)
    c_amount = rng.choice([10, 30, 50, 100], len(c_user), p=[0.30, 0.30, 0.25, 0.15])
    t_first = first_use - rng.integers(3600, 5 * DAY, n_wallet)
    c_time = np.where(c_ord == 0, t_first[c_widx],
                      t_first[c_widx] + (rng.random(len(c_user)) * (A - t_first[c_widx])).astype(np.int64))
    charge_total = np.zeros(n_wallet, dtype=np.int64)
    np.add.at(charge_total, c_widx, c_amount)
    # 시간 순서대로 쌓은 잔액이 어느 시점에도 0 아래로 내려가지 않도록, 처음 모자라는 사용 직전에 부족분만큼 충전을 넣는다.
    # 같은 시각이면 충전이 사용보다 앞선다. 모자라는 지갑이 없을 때까지 반복한다.
    c_widx = np.searchsorted(wallet_users, c_user)
    for rnd in range(1, 50):
        e_widx = np.concatenate([c_widx, widx])
        e_time = np.concatenate([c_time, pass_at])
        e_use = np.concatenate([np.zeros(len(c_widx), dtype=np.int64), np.ones(n_pass, dtype=np.int64)])
        e_amt = np.concatenate([c_amount, -pass_price])
        so = np.lexsort((e_use, e_time, e_widx))
        sw_, st_, sa_ = e_widx[so], e_time[so], e_amt[so]
        cs = np.cumsum(sa_)
        starts = np.r_[0, np.nonzero(sw_[1:] != sw_[:-1])[0] + 1]
        grp = np.repeat(np.arange(len(starts)), np.diff(np.r_[starts, len(sw_)]))
        run = cs - (cs - sa_)[starts][grp]
        neg = np.nonzero(run < 0)[0]
        if len(neg) == 0:
            break
        first_neg = neg[np.unique(sw_[neg], return_index=True)[1]]  # 지갑마다 처음 음수가 되는 위치
        add_w = sw_[first_neg]
        add_amt = ((-run[first_neg] + 9) // 10) * 10
        c_user = np.concatenate([c_user, wallet_users[add_w]])
        c_amount = np.concatenate([c_amount, add_amt])
        c_time = np.concatenate([c_time, st_[first_neg] - 1])
        c_ord = np.concatenate([c_ord, np.full(len(add_w), 99 + rnd)])
        c_widx = np.concatenate([c_widx, add_w])
    else:
        raise RuntimeError("balance fix did not converge")
    charge_total = np.zeros(n_wallet, dtype=np.int64)
    np.add.at(charge_total, c_widx, c_amount)
    balance = charge_total - use_total
    assert balance.min() >= 0

    def idem(u, k):
        d = hashlib.md5(("%d:%d:%d" % (args.seed, u, k)).encode()).digest()
        return str(uuid.UUID(bytes=d, version=4))

    c_key = [idem(u, k) for u, k in zip(c_user.tolist(), c_ord.tolist())]
    h_user = np.concatenate([c_user, pass_user])
    h_time = np.concatenate([c_time, pass_at])
    h_type = np.concatenate([np.full(len(c_user), "CHARGE"), np.full(n_pass, "USE")])
    # 저장값은 부호 포함: 충전은 +수량, 사용은 -수량 (합계가 지갑 잔액)
    h_amount = np.concatenate([c_amount, -pass_price])
    h_ep = np.concatenate([np.full(len(c_user), NULL), pass_ep.astype(str)])
    h_key = np.array(c_key + [NULL] * n_pass)
    h_is_use = np.concatenate([np.zeros(len(c_user), dtype=np.int64), np.ones(n_pass, dtype=np.int64)])
    order = np.lexsort((h_is_use, h_time, h_user))  # 지갑별 시간순, 같은 시각이면 충전이 먼저
    n_hist = len(order)
    write_csv(os.path.join(out, "cookie_histories.csv"), [
        np.arange(1, n_hist + 1), h_user[order], h_type[order], h_amount[order],
        h_ep[order], h_key[order], ts_to_str(h_time[order])])
    log("cookie_histories %d" % n_hist)

    last = np.zeros(n_wallet, dtype=np.int64)
    np.maximum.at(last, np.searchsorted(wallet_users, h_user), h_time)
    # 사용자와 지갑은 1:1이다. 쿠키 활동이 없는 사용자는 잔액 0, 갱신 시각은 가입 시각으로 둔다.
    w_balance = np.zeros(n_user, dtype=np.int64)
    w_updated = u_created.copy()
    w_balance[wallet_users - 1] = balance
    w_updated[wallet_users - 1] = last
    write_csv(os.path.join(out, "cookie_wallets.csv"), [uid, w_balance, ts_to_str(w_updated)])
    with open(os.path.join(out, "wallet_users.txt"), "w") as f:
        f.write("\n".join(map(str, wallet_users.tolist())) + "\n")
    log("cookie_wallets %d (쿠키 활동 있는 지갑 %d)" % (n_user, n_wallet))

    # ---------- 안내 파일 ----------
    res_idx = np.nonzero(~ep_released)[0]
    manifest = {
        "seed": args.seed, "scale": args.scale, "anchor": args.anchor,
        "counts": {"users": n_user, "webtoons": n_work, "episodes": n_total_ep,
                   "episode_images": n_img, "subscriptions": n_sub, "notifications": n_notif,
                   "episode_passes": n_pass, "cookie_wallets": n_user, "cookie_active_wallets": n_wallet, "cookie_histories": n_hist},
        "author_user_ids": [1, n_author],
        "reader_user_ids": [n_author + 1, n_user],
        "wallet_users_file": "wallet_users.txt",
        "popular_webtoon_ids": top_works.tolist(),
        "top_webtoon_subscribers": int(sub_per_work.max()),
        "webtoons_per_weekday": {weekdays[d]: int((wd == d).sum()) for d in range(7)},
        "latest_released_episode": {
            "%d" % (w + 1): {"episodeId": int(ep_start0[w] + n_rel[w]), "episodeNo": int(n_rel[w])}
            for w in (top_works - 1).tolist()},
        "reserved_episodes": [
            {"episodeId": int(i + 1), "webtoonId": int(ep_w[i]), "episodeNo": int(ep_k[i])}
            for i in res_idx.tolist()],
        "paid_now_episode_count": int(len(paid_idx)),
        "note": "미공개 회차는 알림 발송 시각이 비어 있다. 부하 테스트 전에 adjust_open_time을 실행한다.",
    }
    with open(os.path.join(out, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    log("done: %s" % json.dumps(manifest["counts"]))


if __name__ == "__main__":
    main()
