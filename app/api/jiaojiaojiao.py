"""皎皎角短信登录接口。"""

from fastapi import APIRouter

from app.core import jiaojiaojiao_login
from app.models.schema import (
    JiaojiaojiaoSmsCreateIn,
    JiaojiaojiaoSmsCreateOut,
    JiaojiaojiaoSmsLoginIn,
    JiaojiaojiaoSmsSendIn,
    JiaojiaojiaoSmsSessionIn,
    OutBase,
)

router = APIRouter(prefix="/api/login/jiaojiaojiao/sms", tags=["Jiaojiaojiao"])


@router.post(
    "/create",
    response_model=JiaojiaojiaoSmsCreateOut,
    operation_id="createJiaojiaojiaoSms",
)
async def create_sms(body: JiaojiaojiaoSmsCreateIn) -> JiaojiaojiaoSmsCreateOut:
    try:
        session_id, captcha_id = await jiaojiaojiao_login.create_session(
            body.accountId, body.phone.get_secret_value()
        )
    except ValueError:
        raise
    except Exception:
        raise ValueError("皎皎角人机验证加载失败，请稍后重试") from None
    return JiaojiaojiaoSmsCreateOut(sessionId=session_id, captchaId=captcha_id)


@router.post("/send", response_model=OutBase, operation_id="sendJiaojiaojiaoSms")
async def send_sms(body: JiaojiaojiaoSmsSendIn) -> OutBase:
    try:
        await jiaojiaojiao_login.send_sms(
            body.sessionId, body.verification.get_secret_value()
        )
    except ValueError:
        raise
    except Exception:
        raise ValueError("短信发送未完成，请稍后重试") from None
    return OutBase(message="短信已发送，请填写验证码")


@router.post("/login", response_model=OutBase, operation_id="loginJiaojiaojiaoSms")
async def login_sms(body: JiaojiaojiaoSmsLoginIn) -> OutBase:
    try:
        await jiaojiaojiao_login.finish_login(
            body.sessionId, body.smsCode.get_secret_value()
        )
    except ValueError:
        raise
    except Exception:
        raise ValueError("皎皎角登录未完成，请稍后重试") from None
    return OutBase(message="皎皎角登录凭据已自动保存")


@router.post("/cancel", response_model=OutBase, operation_id="cancelJiaojiaojiaoSms")
async def cancel_sms(body: JiaojiaojiaoSmsSessionIn) -> OutBase:
    try:
        jiaojiaojiao_login.cancel_session(body.sessionId)
    except Exception:
        raise ValueError("关闭登录会话未完成，请稍后重试") from None
    return OutBase()
