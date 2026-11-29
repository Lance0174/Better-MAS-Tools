"""官方抽卡接口差异的离线回归。"""

import json

import httpx
import pytest

from app.services.network import network
from app.tools import gacha, miyoushe


@pytest.mark.asyncio
async def test_wuthering_link_passes_the_resource_id_to_each_pool():
    calls = []

    def upstream(request):
        assert request.url.host == "gmserver-api.aki-game2.com"
        body = json.loads(request.content)
        assert body["cardPoolId"] == "synthetic-resource" and body["serverId"]
        calls.append(body["cardPoolType"])
        return httpx.Response(200, json={"code": 0, "data": []})

    source = (
        "https://aki-gm-resources.aki-game.com/aki/gacha/index.html#/record??"
        "svr_id=76402e5b20be2c39f095a152090afddc&player_id=100000000"
        "&record_id=fixture&resources_id=synthetic-resource"
    )
    async with httpx.AsyncClient(transport=httpx.MockTransport(upstream)) as client:
        records, warnings = await gacha.fetch_wuthering(client, source)
    assert not records and not warnings
    assert calls == list(map(str, range(1, 8)))


@pytest.mark.asyncio
async def test_endfield_reads_new_character_pool_from_metadata():
    pool = "E_CharacterGachaPoolType_Example"
    requested_pools = []

    def upstream(request):
        assert request.url.host == "ef-webview.hypergryph.com"
        assert request.url.params["token"] == "fixture"
        match request.url.path:
            case "/api/record/char/meta":
                data = {"tabs": [{"poolType": pool}, {"poolType": pool}]}
            case "/api/record/char":
                requested_pools.append(request.url.params["pool_type"])
                data = {"list": [], "hasMore": False}
            case "/api/record/weapon/pool":
                data = []
            case _:
                pytest.fail("未预期的官方请求")
        return httpx.Response(200, json={"code": 0, "data": data})

    async with httpx.AsyncClient(transport=httpx.MockTransport(upstream)) as client:
        records, warnings = await gacha.fetch_endfield(
            client,
            "https://ef-webview.hypergryph.com/?u8_token=fixture",
            "100000",
            max_pages=1,
        )
    assert not records and not warnings and requested_pools == [pool]


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "game,expected_path",
    [("hk4e_cn", "/event/luna/home"), ("nap_cn", "/event/luna/zzz/home")],
)
async def test_miyoushe_reward_queries_each_games_home_endpoint(
    monkeypatch, game, expected_path
):
    def upstream(request):
        assert request.url.path == expected_path
        assert request.headers["x-rpc-app_version"] == "2.117.0"
        assert request.url.params["act_id"] == miyoushe.GAME_CONFIG[game]["act_id"]
        return httpx.Response(
            200,
            json={"retcode": 0, "data": {"awards": [{"name": "合成奖励", "cnt": 3}]}},
        )

    monkeypatch.setattr(
        network, "transport_factory", lambda: httpx.MockTransport(upstream)
    )
    reward = await miyoushe._fetch_miyoushe_sign_reward(
        "ltuid=1; cookie_token=fixture", miyoushe.GAME_CONFIG[game], 1
    )
    assert reward == "合成奖励x3"
