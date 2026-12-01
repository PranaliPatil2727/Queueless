
from django.urls import path
from . import views

urlpatterns = [
    path('', views.home, name='home'),
    path('login/', views.login_page, name='login'),
    path('register/', views.register_page, name='register'),
    path('services/', views.services_page, name='services'),
    path('client-dashboard/', views.client_dashboard, name='client_dashboard'),
    path('queue-status/', views.queue_status, name='queue_status'),
    path('join-queue/', views.join_queue, name='join_queue'),
    path('logout/', views.logout_page, name='logout'),
    path('leave-queue/', views.leave_queue, name='leave_queue'),
    path('receipt/<int:entry_id>/', views.receipt, name='receipt'),
]

