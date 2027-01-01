package com.example.meeting;

import android.app.Activity;
import android.app.AlertDialog;

final class Disclaimer {
    private static final String TEXT =
            "1. 本应用为免费的个人项目，按“现状”提供，不保证服务持续可用、连接成功或通话质量。\n\n"
            + "2. 连接依赖第三方公共服务器传递加密的连接信息，音视频在设备间点对点传输；对方和网络运营商可能获知你的 IP 地址。\n\n"
            + "3. 知道会议号的人即可加入，请只发给信任的人。管理员功能仅为会议秩序辅助，不是安全保障。\n\n"
            + "4. 远程协助会让对方看到你的屏幕并操作你的手机。请只允许你本人认识并信任的人。"
            + "切勿应陌生人、“客服”“公检法”等要求开启；协助期间不要打开银行、支付应用或输入密码、验证码。\n\n"
            + "5. 未经他人同意，不得录屏、传播他人信息或控制他人设备。禁止将本应用用于任何违法用途，后果由使用者自行承担。\n\n"
            + "6. 因使用本应用造成的数据、财产或其他损失，在法律允许的范围内开发者不承担责任。\n\n"
            + "如果进行重要会议，我们无法保证安全性。";

    static void show(Activity activity, boolean mustAgree, Runnable onAgree) {
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle("免责声明")
                .setMessage(TEXT)
                .setCancelable(!mustAgree)
                .setPositiveButton(mustAgree ? "同意并继续" : "关闭", (d, w) -> onAgree.run());
        if (mustAgree) builder.setNegativeButton("不同意", (d, w) -> activity.finish());
        builder.show();
    }

    private Disclaimer() {}
}
