package example.education;

import com.contentaiops.starter.PlatformStarter;

/** 只将本工程审核过的实现交给宿主。 */
public final class Application {
    /** 执行显式注册，失败时不启动业务进程。 */
    public static void main(String[] args) throws Exception {
        PlatformStarter.run(args, new Education());
    }
}
