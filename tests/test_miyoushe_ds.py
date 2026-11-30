"""米游社移动端 DS 盐值必须与 app 版本配套。

旧盐 24cf11fb14a84f0683e7cadf7c788ba2 与 2.117.0 混用时，
getUserGameRolesByStoken 固定返回 -10001 invalid request，签到拿不到角色列表。
BBS 与角色列表同属移动端接口，必须共用同一组版本盐值。
"""

import hashlib
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from app.tools import miyoushe, miyoushe_bbs  # noqa: E402


def test_app_roles_salt_matches_bbs_mobile_salt():
    assert miyoushe.MIYOUSHE_VERSION == "2.117.0"
    assert miyoushe._APP_ROLES_DS_SALT == miyoushe_bbs.BBS_SALT


def test_app_roles_ds_is_built_from_version_matched_salt():
    timestamp, nonce, digest = miyoushe._generate_ds(app=True).split(",")
    assert timestamp.isdigit()
    assert len(nonce) == 6
    expected = hashlib.md5(
        f"salt={miyoushe._APP_ROLES_DS_SALT}&t={timestamp}&r={nonce}".encode()
    ).hexdigest()
    assert digest == expected
