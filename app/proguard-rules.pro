# LifeHub Release 混淆与资源收缩规则。
#
# kotlinx.serialization、Compose、AndroidX 的消费者规则随依赖自带的 META-INF/proguard 规则生效，
# 这里不重复声明；若后续引入通过反射加载的类或反射式序列化，请在此补充对应的 keep 规则。
